package ru.detective.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import ru.detective.network.DetectivePayloads;

import java.util.ArrayList;
import java.util.List;

    /** Общий журнал дела с тремя вкладками (мышь): журнал, цели, обвинение (несостыковки + голоса за изгнание). */
public final class DetectiveJournalScreen extends Screen {
    private enum Section { JOURNAL, GOALS, ACCUSATION }
    private Section section = Section.JOURNAL;
    private int selected;
    private int scroll;
    private List<RenderedEntry> renderedEntries = List.of();
    private List<RenderedPerson> renderedPeople = List.of();
    private List<RenderedPerson> renderedNames = List.of();
    private List<RenderedPerson> renderedTabs = List.of();
    private List<RenderedPerson> renderedVotes = List.of();
    private long openedAtSequence;

    public DetectiveJournalScreen() {
        super(Component.literal("Журнал расследования"));
        openedAtSequence = DetectiveClientState.lastJournalSequence();
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        extractMenuBackground(g);
        int panelWidth = Math.min(620, width - 32);
        int panelHeight = Math.min(390, height - 32);
        if (panelWidth < 400 || panelHeight < 270) {
            g.centeredText(font, Component.literal("Окно слишком маленькое для журнала"), width / 2, height / 2, 0xFFFFFFFF);
            return;
        }
        int left = (width - panelWidth) / 2, top = (height - panelHeight) / 2;
        int right = left + panelWidth, bottom = top + panelHeight;
        g.fill(left, top, right, bottom, 0xE0101218); outline(g, left, top, right, bottom, 0xFFE5C07B);
        g.centeredText(font, title, width / 2, 12, 0xFFFFFFFF);
        renderedVotes = new ArrayList<>();
        var phase = DetectiveClientState.phase();
        String caseLabel = phase == null ? "Дело · ожидание" : "Дело " + phase.round() + " · " + phaseLabel(phase.phase());
        g.text(font, font.plainSubstrByWidth(caseLabel, 198), left + 10, top + 24, 0xFFE5C07B);
        renderedTabs = new ArrayList<>();
        String[] tabs = {"ЖУРНАЛ", "ЦЕЛИ", "ОБВИНЕНИЕ"};
        int tabX = right - 258;
        for (int i = 0; i < tabs.length; i++) {
            int x = tabX + i * 86;
            g.text(font, tabs[i], x, top + 24, section.ordinal() == i ? 0xFFFFD580 : 0xFFB9C7D0);
            renderedTabs.add(new RenderedPerson(x - 2, top + 21, x + font.width(tabs[i]) + 2, top + 36, i));
        }
        int split = left + Math.min(174, Math.max(142, panelWidth / 3));
        boolean journalPage = section == Section.JOURNAL;
        if (journalPage) g.fill(split, top + 42, split + 1, bottom - 10, 0xFF555555);
        var roster = DetectiveClientState.roster();
        List<Row> people = rosterRows(roster);
        renderedPeople = new ArrayList<>();
        renderedNames = new ArrayList<>();
        int listY = top + 54;
        int listWidth = split - left - 18;
        int rowHeight = Math.max(24, font.lineHeight * 2 + 4);
        for (int i = 0; journalPage && i < people.size() && listY + rowHeight <= bottom - 30; i++, listY += rowHeight) {
            Row row = people.get(i);
            int personMark = DetectiveClientState.textMark("person:" + row.id);
            String mark = switch (personMark) { case -1 -> "× "; case 1 -> "◯ "; default -> ""; };
            int labelLeft = left + 8;
            String label = (i == selected ? "» " : "  ") + (row.dead ? "† " : "") + row.name;
            int textWidth = Math.max(20, listWidth - font.width(mark));
            var nameLines = font.split(Component.literal(label), textWidth);
            if (nameLines.isEmpty()) continue;
            if (!mark.isEmpty()) g.text(font, mark, labelLeft, listY, personMark < 0 ? 0xFFFF6666 : 0xFFFFD580);
            g.text(font, nameLines.get(0), labelLeft + font.width(mark), listY,
                    i == selected ? 0xFFFFD580 : row.dead ? 0xFF888888 : 0xFFE6E6E6);
            int labelRight = labelLeft + font.width(mark) + Math.min(textWidth, font.width(label));
            if (!row.role.isBlank()) {
                String role = row.role.strip();
                // Роль рисуется прямо под строкой имени, никогда не между строк.
                g.text(font, font.plainSubstrByWidth(role, listWidth - 8), labelLeft + 8,
                        listY + font.lineHeight, 0xFF8F9BA6);
            }
            if (personMark == -1)
                g.fill(labelLeft, listY + font.lineHeight / 2, labelRight, listY + font.lineHeight / 2 + 1, 0xFFFF6666);
            else if (personMark == 1)
                outline(g, labelLeft - 2, listY - 2, labelRight + 2, listY + font.lineHeight * 2 + 2, 0xFFFFD580);
            renderedPeople.add(new RenderedPerson(labelLeft - 2, listY - 2, split - 4, listY + rowHeight, i));
            renderedNames.add(new RenderedPerson(labelLeft, listY - 2, split - 4, listY + rowHeight, i));
        }
        List<DetectivePayloads.Journal> all = DetectiveClientState.journal();
        if (all.stream().anyMatch(event -> event.sequence() > openedAtSequence)) {
            openedAtSequence = all.getLast().sequence();
        }
        if (section == Section.GOALS) {
            renderedEntries = List.of();
            // Каждая вкладка — отдельная страница: без боковой панели персонажей и разделителя журнала.
            g.fill(left + 8, top + 42, right - 8, bottom - 28, 0xE0101218);
            drawGoals(g, left, top, right, bottom, phase, all);
            g.centeredText(font, "Колесо мыши — прокрутка · Esc — закрыть", width / 2, bottom - 14, 0xFFAAAAAA);
            return;
        }
        if (section == Section.ACCUSATION) {
            renderedEntries = List.of();
            g.fill(left + 8, top + 42, right - 8, bottom - 28, 0xE0101218);
            drawAccusation(g, left, top, right, bottom, phase, all);
            g.centeredText(font, "Колесо мыши — прокрутка · Esc — закрыть", width / 2, bottom - 14, 0xFFAAAAAA);
            return;
        }
        Row chosen = people.isEmpty() ? new Row("", "Все события", "", false) : people.get(Math.max(0, Math.min(selected, people.size() - 1)));
        List<DetectivePayloads.Journal> entries = all.stream().filter(DetectiveJournalScreen::isReadableJournalEvent).filter(e -> chosen.id.isEmpty()
                ? !"NPC".equals(e.sourceKind()) : "NPC".equals(e.sourceKind()) && chosen.id.equals(e.subject())).toList();
        if (chosen.id.isEmpty()) {
            List<DetectivePayloads.Journal> statements = all.stream().filter(DetectiveJournalScreen::isReadableJournalEvent)
                    .filter(e -> "NPC".equals(e.sourceKind())).toList();
            entries = new ArrayList<>(entries);
            entries.addAll(statements);
            entries.sort(java.util.Comparator.comparingLong(DetectivePayloads.Journal::sequence));
        }
        int contentTop = top + 50;
        int contentBottom = bottom - 30;
        int start = entries.size() - 1 - scroll;
        g.enableScissor(split + 8, contentTop, right - 8, contentBottom);
        int y = contentTop + 3;
        renderedEntries = new ArrayList<>();
        int x = split + 12;
        int available = Math.max(40, right - 24 - x);
        // Записи рисуются как самостоятельные абзацы: строка-заголовок с говорящим,
        // затем текст цитаты, отделённые от следующей записи пустым интервалом.
        for (int i = Math.min(start, entries.size() - 1); i >= 0 && y + font.lineHeight <= contentBottom; i--) {
            var e = entries.get(i);
            int mark = DetectiveClientState.mark(e.sequence());
            String markText = switch (mark) { case 1 -> "◯ "; case -1 -> "× "; default -> ""; };
            boolean testimony = "TESTIMONY".equals(e.eventType());
            String header = testimony ? speakerName(e) : eventLabel(e.eventType()) + " · " + phaseLabel(e.phase());
            if (y + font.lineHeight > contentBottom) break;
            if (!markText.isEmpty()) g.text(font, markText, x, y, mark < 0 ? 0xFFFF6666 : 0xFFFFD580);
            g.text(font, font.plainSubstrByWidth(header, available - font.width(markText)),
                    x + font.width(markText), y, testimony ? 0xFFFFD580 : 0xFFAAAAAA);
            renderedEntries.add(new RenderedEntry(split + 8, y - 2, right - 8, y + font.lineHeight + 2, e));
            y += font.lineHeight + 2;
            for (var line : font.split(Component.literal(humanizeDetail(e)), available)) {
                if (y + font.lineHeight > contentBottom) break;
                drawMarkedText(g, line, x, y, "fact:" + e.sequence(), e.sequence());
                renderedEntries.add(new RenderedEntry(split + 8, y - 2, right - 8, y + font.lineHeight + 2, e));
                y += font.lineHeight + 2;
            }
            y += 8; // интервал между абзацами визуально отделяет высказывания
        }
        g.disableScissor();
        g.centeredText(font, "ЛКМ — обвести · ПКМ — отметить несостыковку · колесо — прокрутка · Esc — закрыть",
                width / 2, bottom - 14, 0xFFAAAAAA);
    }

    private String phaseLabel(String value) { return switch (value) { case "investigation" -> "расследование"; case "accusation" -> "голосование"; case "hunt" -> "охота"; default -> value; }; }

    private static boolean isReadableJournalEvent(DetectivePayloads.Journal event) {
        return switch (event.eventType()) {
            case "TESTIMONY", "CLUE_FOUND", "WITNESS", "NPC_KILLED", "NPC_EXILED",
                 "INVESTIGATOR_CAPTURED", "CONTRADICTION" -> true;
            default -> false;
        };
    }

    private static String eventLabel(String type) {
        return switch (type) {
            case "TESTIMONY" -> "показание";
            case "CONTRADICTION" -> "РАСХОЖДЕНИЕ";
            case "CLUE_FOUND" -> "зацепка";
            case "NPC_KILLED" -> "смерть персонажа";
            case "NPC_EXILED" -> "изгнание";
            case "WITNESS" -> "свидетель";
            case "INVESTIGATOR_CAPTURED" -> "пленение";
            default -> "событие";
        };
    }

    private static String humanizeDetail(DetectivePayloads.Journal event) {
        String detail = event.detail() == null ? "" : event.detail().strip();
        if ("TESTIMONY".equals(event.eventType())) {
            if (detail.startsWith("[")) {
                int end = detail.indexOf(']');
                if (end >= 0 && end + 1 < detail.length()) detail = detail.substring(end + 1).stripLeading();
            }
            return detail;
        }
        return switch (event.eventType()) {
            case "CLUE_FOUND" -> "На месте преступления обнаружена зацепка.";
            case "NPC_KILLED" -> detail.isBlank() ? "Погиб " + event.subject() + "." : detail;
            case "NPC_EXILED" -> detail.isBlank() ? "Из дела выведен " + event.subject() + "." : detail;
            case "INVESTIGATOR_CAPTURED" -> detail.isBlank() ? "Следователь попал в плен." : detail;
            default -> detail;
        };
    }

    /** Имя NPC, давшего показание: из тега "[Имя]" в тексте, иначе из списка жильцов. */
    private static String speakerName(DetectivePayloads.Journal event) {
        String detail = event.detail() == null ? "" : event.detail().strip();
        if (detail.startsWith("[") && detail.indexOf(']') > 0)
            return detail.substring(1, detail.indexOf(']')).strip();
        var roster = DetectiveClientState.roster();
        if (roster != null) {
            int index = roster.ids().indexOf(event.subject());
            if (index >= 0 && index < roster.names().size()) return roster.names().get(index);
        }
        return event.subject();
    }

    private void drawGoals(GuiGraphicsExtractor g, int left, int top, int right, int bottom,
                           DetectivePayloads.Phase phase, List<DetectivePayloads.Journal> all) {
        int y = top + 56;
        g.text(font, "Цели расследования", left + 14, y, 0xFFFFD580); y += 24;
        String active = phase == null
                ? "Дождитесь начала расследования, затем поговорите с каждым жильцом особняка, соберите показания о том, где кто находился во время преступления, и проверьте их алиби."
                : switch (phase.phase()) {
                    case "investigation" -> "Соберите показания каждого жильца особняка: узнайте, где он находился во время преступления, чем занимался и кого видел рядом. Сравните ответы между собой и отметьте факты, которые противоречат друг другу.";
                    case "accusation" -> "Фаза голосования: сверьте собранные показания с отметками несостыковок, выберите наиболее вероятного подозреваемого и проголосуйте за его исключение кнопками в разделе «Обвинение».";
                    case "hunt" -> "Убийца перешёл к охоте: срочно отойдите от всех жильцов, спрячьтесь в дальней комнате и не приближайтесь ни к кому до конца фазы.";
                    default -> "Дождитесь следующего этапа расследования.";
                };
        g.text(font, "ТЕКУЩАЯ ЦЕЛЬ", left + 14, y, 0xFF98C379); y += 15;
        g.textWithWordWrap(font, Component.literal("• " + active), left + 14, y, right - left - 28, 0xFFFFFFFF); y += wrappedHeight(active, right - left - 28) + 12;
        g.text(font, "ВЫПОЛНЕНО", left + 14, y, 0xFF98C379); y += 15;
        long testimonies = all.stream().filter(e -> "TESTIMONY".equals(e.eventType())).count();
        g.textWithWordWrap(font, Component.literal("✓ Собрано показаний: " + testimonies), left + 14, y, right - left - 28, 0xFFB9C7D0);
    }

    /** Страница обвинения: все несостыковки из журнала плюс кликабельные кнопки голосования за изгнание. */
    private void drawAccusation(GuiGraphicsExtractor g, int left, int top, int right, int bottom,
                                DetectivePayloads.Phase phase, List<DetectivePayloads.Journal> all) {
        int y = top + 56;
        var roster = DetectiveClientState.roster();
        var currentPhase = phase;
        boolean voteEnabled = currentPhase != null && "accusation".equals(currentPhase.phase());
        g.text(font, "ГОЛОСОВАНИЕ ЗА ИСКЛЮЧЕНИЕ NPC", left + 14, y, 0xFFFFD580); y += 18;
        if (roster != null && !roster.ids().isEmpty()) {
            int columns = 4, gap = 4;
            int cellWidth = Math.min(160, (right - left - 28 - gap * (columns - 1)) / columns);
            int cellHeight = 24;
            for (int i = 0; i < Math.min(8, roster.ids().size()); i++) {
                int col = i % columns, row = i / columns;
                int x1 = left + 14 + col * (cellWidth + gap), y1 = y + row * (cellHeight + 3);
                int x2 = x1 + cellWidth, y2 = y1 + cellHeight;
                String id = roster.ids().get(i), name = roster.names().get(i);
                int count = voteEnabled ? DetectiveClientState.kickVoteCount(id) : 0;
                g.fill(x1, y1, x2, y2, count > 0 ? 0xB04A2025 : 0xB0202730);
                outline(g, x1, y1, x2, y2, 0xFF56616C);
                int textColor = roster.dead().get(i) ? 0xFF888888 : 0xFFE6E6E6;
                String shownName = font.plainSubstrByWidth(name, cellWidth - 6);
                g.text(font, shownName, x1 + 3, y1 + 7, textColor);
                if (count > 0) drawVoteSlash(g, x1, y1, x2, y2, false, i);
                if (count > 1) drawVoteSlash(g, x1, y1, x2, y2, true, i);
                // Счётчик рисуется последним: он не должен перекрываться перечёркиваниями
                // и не должен обрезаться вместе с длинным именем.
                if (count > 0)
                    g.text(font, count + "/2", x2 - font.width(count + "/2") - 3, y1 + 7, 0xFFFFD580);
                if (voteEnabled && !roster.dead().get(i)) renderedVotes.add(new RenderedPerson(x1, y1, x2, y2, i));
            }
            y += 24 * 2 + 3 + 16;
        }
        g.text(font, "ОТМЕЧЕННЫЕ НЕСОСТЫКОВКИ", left + 14, y, 0xFFFF5A5A); y += 18;
        int contentBottom = bottom - 28;
        g.enableScissor(left + 8, y, right - 8, contentBottom);
        // Автоматически найденные сервером расхождения показаний — это улики,
        // по которым вычисляется лжец. Ручные пометки игрока остаются дополнением.
        List<DetectivePayloads.Journal> contradictions = all.stream()
                .filter(DetectiveJournalScreen::isReadableJournalEvent)
                .filter(e -> "CONTRADICTION".equals(e.eventType())
                        || DetectiveClientState.mark(e.sequence()) == -1)
                .sorted(java.util.Comparator.comparingLong(DetectivePayloads.Journal::sequence))
                .toList();
        int startY = y + 3;
        for (var e : contradictions) {
            if (startY + font.lineHeight > contentBottom) break;
            String prefix = phaseLabel(e.phase()) + " · " + eventLabel(e.eventType()) + ": ";
            int x = left + 16;
            int available = Math.max(40, right - 24 - x);
            List<net.minecraft.util.FormattedCharSequence> lines = font.split(Component.literal(prefix + humanizeDetail(e)), available);
            for (var line : lines) {
                if (startY + font.lineHeight > contentBottom) break;
                g.text(font, line, x, startY, 0xFFFF9A9A);
                startY += font.lineHeight + 2;
            }
            startY += 4;
        }
        if (contradictions.isEmpty())
            g.text(font, "Расхождений пока нет. Зачеркните факт в журнале правой кнопкой мыши.", left + 16, startY, 0xFF8F9BA6);
        g.disableScissor();
    }

    private int wrappedHeight(String text, int width) {
        return Math.max(1, font.split(Component.literal(text), width).size()) * font.lineHeight;
    }

    private List<Row> rosterRows(DetectivePayloads.Roster roster) {
        List<Row> rows = new ArrayList<>(); rows.add(new Row("", "Все события", "", false));
        if (roster != null) for (int i = 0; i < roster.ids().size(); i++)
            rows.add(new Row(roster.ids().get(i), roster.names().get(i), roster.roles().get(i), roster.dead().get(i)));
        return rows;
    }
    private record Row(String id, String name, String role, boolean dead) {}
    private record RenderedEntry(int left, int top, int right, int bottom, DetectivePayloads.Journal entry) {}
    private record RenderedPerson(int left, int top, int right, int bottom, int index) {}

    private void drawMarkedText(GuiGraphicsExtractor g, net.minecraft.util.FormattedCharSequence text,
                                int x, int y, String key, long sequence) {
        int mark = DetectiveClientState.textMark(key);
        int color = mark == -1 || DetectiveClientState.mark(sequence) == -1 ? 0xFF999999 : 0xFFE6E6E6;
        g.text(font, text, x, y, color);
        int width = font.width(text);
        if (DetectiveClientState.selected(key) || mark == 1)
            outline(g, x - 2, y - 1, x + width + 2, y + font.lineHeight + 1, 0xFFFFD580);
        if (mark == -1) {
            if (DetectiveClientState.selected(key))
                g.fill(x, y, x + width, y + font.lineHeight, 0x30FF6666);
            g.fill(x, y + 4, x + width, y + 5, 0xFFFF6666);
        }
    }

    /** outline() в 26.1 принимает x, y, ширину, высоту — конвертируем из координат углов. */
    private static void outline(GuiGraphicsExtractor g, int left, int top, int right, int bottom, int color) {
        g.outline(left, top, right - left, bottom - top, color);
    }

    @Override public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
        double mx = event.x(), my = event.y();
        boolean rightClick = event.button() == 1;
        if (event.button() != 0 && !rightClick) return super.mouseClicked(event, doubleClick);
        for (RenderedPerson tab : renderedTabs) if (mx >= tab.left && mx <= tab.right && my >= tab.top && my <= tab.bottom) {
            section = Section.values()[tab.index]; scroll = 0; selected = 0;
            renderedEntries = List.of(); renderedPeople = List.of(); renderedNames = List.of();
            return true;
        }
        for (RenderedPerson vote : renderedVotes) if (mx >= vote.left && mx <= vote.right && my >= vote.top && my <= vote.bottom) {
            var roster = DetectiveClientState.roster();
            if (roster != null && vote.index < roster.ids().size())
                net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
                        new DetectivePayloads.KickVote(roster.ids().get(vote.index)));
            return true;
        }
        if (section == Section.JOURNAL) {
            for (RenderedPerson person : renderedNames) if (mx >= person.left && mx <= person.right && my >= person.top && my <= person.bottom) {
                if (rightClick && person.index > 0) {
                    Row row = rosterRows(DetectiveClientState.roster()).get(person.index);
                    DetectiveClientState.cycleTextMark("person:" + row.id);
                } else if (!rightClick) {
                    // ЛКМ выбирает, включая пункт «Все события» (индекс 0).
                    selected = person.index; scroll = 0;
                }
                return true;
            }
            for (RenderedPerson person : renderedPeople) if (mx >= person.left && mx <= person.right && my >= person.top && my <= person.bottom) {
                if (person.index == 0) { selected = 0; scroll = 0; }
                return true;
            }
            for (RenderedEntry row : renderedEntries) if (mx >= row.left && mx <= row.right && my >= row.top && my <= row.bottom) {
                // ЛКМ обводит факт, ПКМ помечает его как несостыковку.
                DetectiveClientState.cycleMark(row.entry.sequence(), rightClick ? -1 : 1);
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (scrollY != 0) {
            scroll = Math.max(0, scroll + (scrollY > 0 ? 1 : -1));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    private void drawVoteSlash(GuiGraphicsExtractor g, int x1, int y1, int x2, int y2, boolean second, int seed) {
        // Два намеренно разных, слегка неровных штриха обозначают один и два голоса.
        // Толщина 2 px и контрастный цвет: 1-пиксельная линия на тёмной ячейке не читается.
        int inset = 4 + seed % 3;
        int ax = x1 + inset, ay = y1 + 5 + seed % 4;
        int bx = x2 - inset, by = y2 - 5 - seed % 3;
        if (second) { ax = x1 + 7; ay = y2 - 5; bx = x2 - 6; by = y1 + 6; }
        int steps = Math.max(Math.abs(bx - ax), Math.abs(by - ay));
        int color = second ? 0xFFFF5A5A : 0xFFFF8A7A;
        for (int i = 0; i <= steps; i++) {
            float t = i / (float) Math.max(1, steps);
            int x = Math.round(ax + (bx - ax) * t);
            int y = Math.round(ay + (by - ay) * t);
            g.fill(x, y, x + 2, y + 2, color);
        }
    }

    @Override public boolean isPauseScreen() { return false; }
}
