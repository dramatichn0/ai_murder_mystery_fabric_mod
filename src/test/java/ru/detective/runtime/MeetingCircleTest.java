package ru.detective.runtime;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import ru.detective.core.casefile.MansionRoom;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MeetingCircleTest {
    private static MansionRoom hall() {
        return MansionRoom.all().stream()
                .filter(room -> room.id().equals("great_hall")).findFirst().orElseThrow();
    }

    @Test
    void greatHallCenterIsAnchoredAtMinus39Minus24() {
        MansionRoom hall = hall();
        assertEquals(-39, hall.centerX());
        assertEquals(24, hall.centerZ());
    }

    @Test
    void positionsFormRingOfEightBlocksAroundCenter() {
        MansionRoom hall = hall();
        List<BlockPos> points = MeetingCircle.positions(hall);
        assertEquals(8, points.size());
        int cx = hall.centerX(), cz = hall.centerZ(), y = hall.minBlockY();

        // Оси: ровно 3 блока от центра в каждую сторону.
        assertTrue(points.contains(new BlockPos(cx + 3, y, cz)));
        assertTrue(points.contains(new BlockPos(cx, y, cz + 3)));
        assertTrue(points.contains(new BlockPos(cx - 3, y, cz)));
        assertTrue(points.contains(new BlockPos(cx, y, cz - 3)));

        // Все точки лежат в пределах 3 блоков по осям от центра и внутри зала.
        for (BlockPos p : points) {
            assertEquals(y, p.getY());
            assertTrue(Math.abs(p.getX() - cx) <= 3 && Math.abs(p.getZ() - cz) <= 3);
            assertTrue(hall.contains(p.getX(), p.getY(), p.getZ()));
        }
    }

    @Test
    void positionsAreDeterministicAndStartAtPositiveX() {
        MansionRoom hall = hall();
        List<BlockPos> points = MeetingCircle.positions(hall);
        assertEquals(points, MeetingCircle.positions(hall));
        assertEquals(new BlockPos(hall.centerX() + 3, hall.minBlockY(), hall.centerZ()), points.get(0));
    }

    @Test
    void radiusIsThree() {
        assertEquals(3, MeetingCircle.RADIUS);
    }
}
