package ru.detective.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DetectiveMusicTest {
    @Test
    void mapsPhaseToTrack() {
        assertEquals(DetectiveMusic.Track.HUNT, DetectiveMusic.map("hunt"));
        assertEquals(DetectiveMusic.Track.UNPLEASING, DetectiveMusic.map("investigation"));
        assertEquals(DetectiveMusic.Track.UNPLEASING, DetectiveMusic.map("meeting"));
        assertEquals(DetectiveMusic.Track.UNPLEASING, DetectiveMusic.map("accusation"));
    }

    @Test
    void mapsInactivePhasesToNone() {
        assertEquals(DetectiveMusic.Track.NONE, DetectiveMusic.map("lobby"));
        assertEquals(DetectiveMusic.Track.NONE, DetectiveMusic.map("loading"));
        assertEquals(DetectiveMusic.Track.NONE, DetectiveMusic.map("results"));
        assertEquals(DetectiveMusic.Track.NONE, DetectiveMusic.map(null));
        assertEquals(DetectiveMusic.Track.NONE, DetectiveMusic.map(""));
        assertEquals(DetectiveMusic.Track.NONE, DetectiveMusic.map("unknown"));
    }
}
