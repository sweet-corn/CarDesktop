package com.cardesk.home;

import org.junit.Test;
import static org.junit.Assert.*;

public class MapLaunchResultTest {
    @Test public void explicitRejectionWinsOverSuccessfulExitCode() {
        assertTrue(MapLaunchResult.unsupported("应用不支持在辅显示屏上显示"));
        assertTrue(MapLaunchResult.unsupported("Activity does not support secondary displays"));
        assertFalse(MapLaunchResult.accepted("App doesn't support secondary display\nMAP_RESULT:0"));
    }

    @Test public void transientOrOtherFailuresAreNotCached() {
        assertFalse(MapLaunchResult.unsupported("ADB操作正在执行，请稍候"));
        assertFalse(MapLaunchResult.unsupported("Permission Denial: not allowed to launch on display 11"));
        assertFalse(MapLaunchResult.accepted("Permission Denial: not allowed to launch on display 11\nMAP_RESULT:0"));
        assertFalse(MapLaunchResult.accepted("MAP_RESULT:01"));
        assertTrue(MapLaunchResult.accepted("Starting: Intent { ... }\r\nMAP_RESULT:0"));
    }
}
