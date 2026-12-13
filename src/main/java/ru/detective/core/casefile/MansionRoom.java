package ru.detective.core.casefile;

import java.util.List;
import java.util.Optional;

/** Именованная прямоугольная комната/зона по включительным координатам блоков Minecraft. */
public record MansionRoom(String id, String name, int minX, int minY, int minZ,
                          int maxX, int maxY, int maxZ) {
    public MansionRoom {
        if (id == null || id.isBlank() || name == null || name.isBlank()
                || minX > maxX || minY > maxY || minZ > maxZ)
            throw new IllegalArgumentException("Некорректная область комнаты");
    }

    public boolean contains(int x, int y, int z) {
        return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
    }

    public boolean contains(double x, double y, double z) {
        return contains(floor(x), floor(y), floor(z));
    }

    public int centerX() { return (minX + maxX) / 2; }
    public int centerY() { return (minY + maxY) / 2; }
    public int centerZ() { return (minZ + maxZ) / 2; }
    public int minBlockY() { return minY; }
    public int maxBlockY() { return maxY; }

    /** Человекочитаемое название с правильным русским предлогом для диалогов и журнала. */
    public String inRoom() {
        return switch (id) {
            case "garden" -> "в саду";
            case "cafe_1", "cafe_2" -> "в " + name;
            case "library" -> "в библиотеке";
            case "dining" -> "в столовой";
            case "kitchen" -> "на кухне";
            case "great_hall" -> "в главном зале";
            case "stair_1", "stair_2", "stair_3" -> "на " + name;
            case "stair_landing", "upper_landing" -> "на " + name;
            case "restroom" -> "в уборной";
            case "left_bedroom_corridor", "center_bedroom_corridor", "right_bedroom_corridor", "owner_corridor" -> "в " + name;
            case "owner_office" -> "в кабинете хозяина";
            default -> "в " + name;
        };
    }

    public static List<MansionRoom> all() { return ROOMS; }

    public static Optional<MansionRoom> at(double x, double y, double z) {
        return ROOMS.stream().filter(room -> room.contains(x, y, z)).findFirst();
    }

    public static String nameAt(double x, double y, double z) {
        return at(x, y, z).map(MansionRoom::name).orElse("особняке");
    }

    /** Имя комнаты для префикса в чате: «кухня», «главный зал»; вне зон — «особняк». */
    public static String chatNameAt(double x, double y, double z) {
        return at(x, y, z).map(MansionRoom::name).orElse("особняк");
    }

    private static int floor(double value) { return (int) Math.floor(value); }

    private static MansionRoom room(String id, String name, int x1, int y1, int z1, int x2, int y2, int z2) {
        return new MansionRoom(id, name, Math.min(x1, x2), Math.min(y1, y2), Math.min(z1, z2),
                Math.max(x1, x2), Math.max(y1, y2), Math.max(z1, z2));
    }

    private static final List<MansionRoom> ROOMS = List.of(
            room("garden", "сад", -1, 0, 43, -24, 0, 19),
            room("cafe_1", "малый кафетерий", -69, 1, 34, -56, 1, 43),
            room("cafe_2", "большой кафетерий", -69, 1, 15, -56, 1, 6),
            room("library", "библиотека", -54, 1, 43, -26, 1, 34),
            room("dining", "столовая", -54, 1, 15, -26, 1, 6),
            room("kitchen", "кухня", -24, 1, 6, -1, 1, 17),
            room("great_hall", "главный зал", -52, 1, 17, -26, 1, 32),
            room("stair_1", "лестница у библиотеки", -36, 1, 30, -30, 5, 28),
            room("stair_2", "лестница у столовой", -36, 1, 19, -30, 5, 21),
            room("stair_landing", "площадка у лестниц", -30, 5, 19, -26, 5, 30),
            room("stair_3", "лестница на второй этаж", -29, 5, 26, -34, 8, 23),
            room("upper_landing", "верхняя площадка", -35, 8, 33, -51, 8, 18),
            room("restroom", "уборная", -37, 8, 43, -26, 8, 32),
            room("left_bedroom_corridor", "коридор у спален", -69, 8, 43, -46, 8, 37),
            room("center_bedroom_corridor", "центральный коридор", -69, 8, 27, -52, 8, 22),
            room("right_bedroom_corridor", "коридор у кабинета", -46, 8, 7, -69, 8, 12),
            room("bedroom_1", "спальня 1", -69, 8, 23, -53, 8, 35),
            room("bedroom_2", "спальня 2", -69, 8, 14, -53, 8, 20),
            room("owner_corridor", "коридор к кабинету", -37, 8, 6, -24, 8, 17),
            room("owner_office", "кабинет хозяина", -22, 8, 6, -1, 8, 17)
    );
}
