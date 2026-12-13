"""Быстрый путь декодирования sub-loop предиктора кодов Qwen3-TTS через CUDA-графы.

Штатный рантайм запускает вложенный HF `generate()` на каждом шаге talker
(15 последовательных форвардов на аудио-токен). На Windows/WDDM каждый запуск
ядра стоит ~50 мкс, из-за чего модель ~8x медленнее реального времени при
простаивающем GPU. Модуль заменяет вложенный generate одним циклом,
захваченным в CUDA-граф: один реплей на аудио-токен вместо ~7500 запусков ядер.

Семантика повторена точно (проверено по modeling_qwen3_tts.py):
  - вход prefill всегда (B, 2, hidden): [past_hidden, last_id_hidden]
  - токен группы g сэмплируется из lm_head[g]; входы декодирования —
    codec_embedding[g-1]; g = 0..num_code_groups-2, без ранней остановки
  - сэмплирование: temperature -> top-k -> multinomial (top_p == 1.0)
При любом расхождении или ошибке захвата — откат на штатный HF generate.
"""
from __future__ import annotations

import os, time
import torch
from types import SimpleNamespace


class _GraphedSubtalker:
    """Один CUDA-граф на (batch, параметры сэмплирования); статические формы."""

    def __init__(self, pred, batch: int, temperature: float, top_k: int, top_p: float):
        from transformers.cache_utils import StaticCache
        self.pred = pred
        self.batch = batch
        cfg = pred.config
        self.steps = cfg.num_code_groups - 1           # 15 lm heads / embeddings
        hidden = pred.model.config.hidden_size         # 1024
        self.hidden = hidden
        dtype = next(pred.parameters()).dtype
        self.dtype = dtype
        max_len = 2 + self.steps                       # prefill 2 + 14 decode slots
        self.cache = StaticCache(config=cfg, batch_size=batch, max_cache_len=max_len,
                                 device=torch.device("cuda"), dtype=dtype)
        self.prefill = torch.zeros(batch, 2, hidden, device="cuda", dtype=dtype)
        self.cur = torch.zeros(batch, 1, device="cuda", dtype=torch.long)
        self.out = torch.zeros(batch, self.steps, device="cuda", dtype=torch.long)
        # Предвыделенные константы: аллокации и H2D-копии запрещены при захвате графа.
        self._positions = [torch.tensor([[g + 1]], device="cuda", dtype=torch.long) for g in range(self.steps)]
        self._prefill_pos = torch.arange(2, device="cuda").unsqueeze(0)
        self._mask = torch.ones(batch, 2 + self.steps, device="cuda", dtype=torch.long)
        self.temperature, self.top_k, self.top_p = temperature, top_k, top_p
        self._graph = None
        self._capture()

    def _sample(self, logits: torch.Tensor) -> torch.Tensor:
        logits = logits[:, -1, :].float()
        if self.temperature and self.temperature != 1.0:
            logits = logits / self.temperature
        if self.top_k and 0 < self.top_k < logits.shape[-1]:
            kth = torch.topk(logits, self.top_k, dim=-1).values[..., -1:]
            logits = logits.masked_fill(logits < kth, float("-inf"))
        return torch.multinomial(torch.softmax(logits, dim=-1), 1)

    def _body(self) -> None:
        pred, cache = self.pred, self.cache
        # Prefill: 2 токена -> токен группы 0 через lm_head[0].
        mask = self._mask
        out = pred.model(inputs_embeds=pred.small_to_mtp_projection(self.prefill),
                         attention_mask=mask, position_ids=self._prefill_pos,
                         cache_position=torch.arange(2, device="cuda"),
                         past_key_values=cache, use_cache=True)
        tok = self._sample(pred.lm_head[0](out.last_hidden_state))
        self.out[:, 0] = tok.squeeze(-1)
        self.cur.copy_(tok)
        # Декодирование: 14 шагов по одному токену, эмбеддинги/головы по группам.
        for g in range(1, self.steps):
            emb = pred.model.codec_embedding[g - 1](self.cur)
            p = self._positions[g]
            out = pred.model(inputs_embeds=emb, attention_mask=mask,
                             position_ids=p, cache_position=p.squeeze(0),
                             past_key_values=cache, use_cache=True)
            tok = self._sample(pred.lm_head[g](out.last_hidden_state))
            self.out[:, g] = tok.squeeze(-1)
            self.cur.copy_(tok)

    def _capture(self) -> None:
        self._warmup()
        g = torch.cuda.CUDAGraph()
        with torch.cuda.graph(g):
            self._body()
        self._graph = g

    def _warmup(self) -> None:
        # Разогрев аллокаторов и автотюнинга вне захвата (обязателен перед захватом графа).
        s = torch.cuda.Stream()
        s.wait_stream(torch.cuda.current_stream())
        with torch.cuda.stream(s):
            for _ in range(3):
                self._body()
        torch.cuda.current_stream().wait_stream(s)
        torch.cuda.synchronize()

    def replay(self, inputs_embeds: torch.Tensor) -> torch.Tensor:
        # Warmup испортил KV-кэш при захвате; несброшенный кэш ломает
        # каждый реплей до сброса (как в fast_talker.load_request).
        self.cache.reset()
        self.prefill.copy_(inputs_embeds)
        self._graph.replay()
        return self.out


def install(qwen_model, warnings: list | None = None) -> bool:
    """Заменяет вложенный HF generate предиктора кодов на цикл в CUDA-графе.

    True — быстрый путь активен; при любой ошибке штатный generate остается
    нетронутым, поведение не деградирует.
    """
    if os.environ.get("DETECTIVE_TTS_EAGER") == "1":
        return False
    pred = qwen_model.talker.code_predictor
    if not torch.cuda.is_available():
        return False
    stock = pred.generate
    graphs: dict = {}

    def fast_generate(inputs_embeds=None, max_new_tokens=None, do_sample=True,
                      top_p=1.0, top_k=50, temperature=0.9, output_hidden_states=False,
                      return_dict_in_generate=False, **kwargs):
        try:
            steps = pred.config.num_code_groups - 1
            if (inputs_embeds is None or inputs_embeds.dim() != 3 or inputs_embeds.shape[1] != 2
                    or max_new_tokens != steps or not do_sample or top_p != 1.0 or top_k <= 0):
                raise ValueError("неподдерживаемые аргументы generate для быстрого пути")
            batch = inputs_embeds.shape[0]
            key = (batch, float(temperature), int(top_k))
            g = graphs.get(key)
            if g is None:
                started = time.monotonic()
                g = _GraphedSubtalker(pred, batch, float(temperature), int(top_k), float(top_p))
                graphs[key] = g
                if warnings is not None:
                    warnings.append(f"быстрый subtalker захвачен (batch={batch}) за {time.monotonic()-started:.1f}с")
            seq = g.replay(inputs_embeds)
            return SimpleNamespace(sequences=seq.clone())
        except Exception as e:
            if warnings is not None and not getattr(fast_generate, "_warned", False):
                warnings.append(f"быстрый subtalker отключен, откат на штатный generate: {type(e).__name__}: {e}")
                fast_generate._warned = True
            return stock(inputs_embeds=inputs_embeds, max_new_tokens=max_new_tokens,
                         do_sample=do_sample, top_p=top_p, top_k=top_k,
                         temperature=temperature, output_hidden_states=output_hidden_states,
                         return_dict_in_generate=return_dict_in_generate, **kwargs)

    pred.generate = fast_generate
    return True
