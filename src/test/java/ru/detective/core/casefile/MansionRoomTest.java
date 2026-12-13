package ru.detective.core.casefile;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MansionRoomTest {
    @Test
    void normalizesOppositeCornersAndUsesInclusiveBlockBounds() {
        MansionRoom cafe = MansionRoom.all().stream().filter(room -> room.id().equals("cafe_1")).findFirst().orElseThrow();
        assertTrue(cafe.contains(-69, 1, 34));
        assertTrue(cafe.contains(-56, 1, 43));
        assertTrue(cafe.contains(-62, 1, 39));
        assertFalse(cafe.contains(-55, 1, 39));
    }

    @Test
    void distinguishesGroundAndUpperFloorAreas() {
        assertEquals("кухня", MansionRoom.nameAt(-10.5, 1, 10.5));
        assertEquals("кабинет хозяина", MansionRoom.nameAt(-10.5, 8, 10.5));
    }

    @Test
    void preservesStairAreasAndAllProvidedRooms() {
        assertEquals(20, MansionRoom.all().size());
        assertTrue(MansionRoom.all().stream().anyMatch(room -> room.id().equals("stair_1")
                && room.contains(-33, 3, 29)));
    }

    @Test
    void bedroomsUsePlayerProvidedCoordinates() {
        MansionRoom bedroom2 = MansionRoom.all().stream().filter(room -> room.id().equals("bedroom_2")).findFirst().orElseThrow();
        assertEquals("спальня 2", bedroom2.name());
        assertTrue(bedroom2.contains(-69, 8, 14));
        assertTrue(bedroom2.contains(-53, 8, 20));
        assertFalse(bedroom2.contains(-52, 8, 17));
    }

    @Test
    void roomNamesArePhraseReadyForJournalAndNpcTestimony() {
        assertEquals("на кухне", MansionRoom.all().stream().filter(room -> room.id().equals("kitchen")).findFirst().orElseThrow().inRoom());
        assertEquals("в библиотеке", MansionRoom.all().stream().filter(room -> room.id().equals("library")).findFirst().orElseThrow().inRoom());
        assertEquals("в кабинете хозяина", MansionRoom.all().stream().filter(room -> room.id().equals("owner_office")).findFirst().orElseThrow().inRoom());
    }

    @Test
    void chatNameAtReturnsBareRoomNameAndNominativeFallback() {
        assertEquals("кухня", MansionRoom.chatNameAt(-10.5, 1, 10.5));
        assertEquals("кабинет хозяина", MansionRoom.chatNameAt(-10.5, 8, 10.5));
        assertEquals("особняк", MansionRoom.chatNameAt(1000, 1, 1000));
    }

    @Test
    void gardenIsARecognizedOutdoorArea() {
        assertEquals("сад", MansionRoom.nameAt(-12.5, 0, 30.5));
        assertEquals("в саду", MansionRoom.all().stream().filter(room -> room.id().equals("garden"))
                .findFirst().orElseThrow().inRoom());
    }
}
