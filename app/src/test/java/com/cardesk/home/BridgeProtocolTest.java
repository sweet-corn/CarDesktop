package com.cardesk.home;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class BridgeProtocolTest {
    @Test public void chunkedLinesAndOversizedLineAreHandled() {
        AdbConnectionManager.LineBuffer parser = new AdbConnectionManager.LineBuffer();
        List<String> lines = new ArrayList<>();
        parser.append("CARDESK_SNAP", lines::add);
        parser.append("SHOT:{\"protocol\":3}\r\nfirst\n", lines::add);
        assertEquals(2, lines.size());
        assertEquals("CARDESK_SNAPSHOT:{\"protocol\":3}", lines.get(0));
        StringBuilder large = new StringBuilder();
        for (int i = 0; i < 33000; i++) large.append('x');
        parser.append(large.toString() + "\nnext\n", lines::add);
        assertEquals(3, lines.size());
        assertEquals("next", lines.get(2));
    }
    @Test public void bridgeCommandsAreClosedVocabulary() {
        assertTrue(VehicleBridge.isClimateCommand("power:toggle"));
        assertTrue(VehicleBridge.isClimateCommand("cycle:toggle"));
        assertTrue(VehicleBridge.isClimateCommand("temp:1:+"));
        assertTrue(VehicleBridge.isClimateCommand("temp:2:-"));
        assertFalse(VehicleBridge.isClimateCommand("temp:3:+"));
        assertFalse(VehicleBridge.isClimateCommand("temp:1:+;id"));
        assertFalse(VehicleBridge.isClimateCommand("power:1;reboot"));
        try { VehicleBridge.startCommand("power:1;reboot"); fail(); }
        catch (IllegalArgumentException expected) { }
    }
    @Test public void climateCommandsRejectUnknownStatesAndUnconfirmedTemperatureRanges() {
        assertEquals(1, ClimateValues.toggle(0));
        assertEquals(0, ClimateValues.toggle(1));
        assertEquals(25, ClimateValues.celsiusStep(1, 24, 1));
        assertEquals(23, ClimateValues.celsiusStep(1, 24, -1));
        assertThrows(IllegalStateException.class, () -> ClimateValues.toggle(-1));
        assertThrows(IllegalStateException.class, () -> ClimateValues.requireOn(0));
        assertThrows(IllegalStateException.class, () -> ClimateValues.celsiusStep(0, 72, 1));
        assertThrows(IllegalStateException.class, () -> ClimateValues.celsiusStep(1, 33, 1));
    }
}
