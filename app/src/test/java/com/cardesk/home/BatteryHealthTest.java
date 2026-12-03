package com.cardesk.home;

import org.junit.Test;
import static org.junit.Assert.*;

public class BatteryHealthTest {
    @Test public void readsReferenceIntegerAndFloatFormats() {
        assertEquals(98.0, BatteryHealth.percent("Result: Parcel(00000062 'b...')"), .001);
        assertEquals(96.3, BatteryHealth.percent("Result: Parcel(00000000 000003c3 '........')"), .001);
        assertEquals(96.3, BatteryHealth.percent("Result: Parcel(\r\n  0x00000000: 00000000 0000259e\r\n)"), .001);
        String ratio = String.format(java.util.Locale.ROOT, "%08x", Float.floatToRawIntBits(.975f));
        assertEquals(97.5, BatteryHealth.percent("Result: Parcel(00000000)\r\nCARDESK_SOH_FLOAT\r\nResult: Parcel(00000000 " + ratio + ")"), .001);
    }

    @Test public void doesNotTurnErrorsIntoReadings() {
        assertNull(BatteryHealth.percent("Permission Denial\nCARDESK_SOH_FLOAT\nService autoservice does not exist"));
        assertNull(BatteryHealth.percent("Result: Parcel(00000001 00000064)"));
        assertNull(BatteryHealth.percent("Result: Parcel(0000ffff)\nCARDESK_SOH_FLOAT\nResult: Parcel(7fc00000)"));
    }
}
