package ru.detective.runtime;

import net.minecraft.core.BlockPos;
import ru.detective.core.casefile.MansionRoom;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Рассадка ботов в главном зале во время голосования: строго по кругу радиуса 3
 * от центра зала. Центр — якорь, точки идут по часовой стрелке, чтобы боты
 * распределялись детерминированно и не сходились в случайный квадрат.
 */
public final class MeetingCircle {
    private MeetingCircle() { }

    /** Радиус круга в блоках от центра главного зала. */
    public static final int RADIUS = 3;

    /**
     * Возвращает 8 точек круга радиуса RADIUS вокруг центра комнаты.
     * Первая — строго в одну сторону (positive X), дальше по часовой стрелке.
     * Диагональные точки округляются к ближайшему блоку, поэтому расстояние
     * до центра ≈3 блока (ровно 3 для осей и √18≈4.24 для углов — ближайшие
     * целые блоки к окружности радиуса 3).
     */
    public static List<BlockPos> positions(MansionRoom hall) {
        int cx = hall.centerX();
        int cz = hall.centerZ();
        int y = hall.minBlockY();
        Set<BlockPos> unique = new LinkedHashSet<>();
        for (int i = 0; i < 8; i++) {
            double angle = 2.0 * Math.PI * i / 8.0;
            int x = (int) Math.round(cx + RADIUS * Math.cos(angle));
            int z = (int) Math.round(cz + RADIUS * Math.sin(angle));
            unique.add(new BlockPos(x, y, z));
        }
        return List.copyOf(unique);
    }
}
