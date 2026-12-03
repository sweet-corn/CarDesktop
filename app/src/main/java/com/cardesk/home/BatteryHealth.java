package com.cardesk.home;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Read-only SOH field identified in QGZm's battery diagnostics. */
final class BatteryHealth {
    private static final int STATISTICS_GROUP = 1014;
    private static final int SOH_FIELD = 0x44400028;
    private static final Pattern PAYLOAD = Pattern.compile("(?:Parcel\\(\\s*|(?m)^\\s*0x0+:\\s*)([0-9a-fA-F]{8})(?:[ \\t]+([0-9a-fA-F]{8}))?(?=[ \\t\\r\\n)'])");
    private BatteryHealth() { }

    static String command() {
        return "service call autoservice 5 i32 " + STATISTICS_GROUP + " i32 " + SOH_FIELD + " 2>&1; echo CARDESK_SOH_FLOAT; "
            + "service call autoservice 7 i32 " + STATISTICS_GROUP + " i32 " + SOH_FIELD + " 2>&1";
    }

    static Double percent(String response) {
        String[] replies = response.split("(?m)^CARDESK_SOH_FLOAT\\r?$", 2);
        Integer integer = word(replies[0]);
        Double valid = integer == null ? null : normalize(integer.doubleValue());
        if (valid != null || replies.length < 2) return valid;
        Integer bits = word(replies[1]);
        if (bits == null) return null;
        double value = Float.intBitsToFloat(bits);
        if (value > 0 && value <= 1.5) value *= 100;
        return normalize(value);
    }

    private static Integer word(String reply) {
        Matcher match = PAYLOAD.matcher(reply);
        if (!match.find()) return null;
        long first = Long.parseLong(match.group(1), 16);
        if (match.group(2) == null) return (int) first;
        return first == 0 ? (int) Long.parseLong(match.group(2), 16) : null;
    }

    private static Double normalize(double value) {
        if (value > 1005 && value <= 10050) value /= 100;
        else if (value > 100.5 && value <= 1005) value /= 10;
        return value >= .1 && value <= 100.5 ? value : null;
    }
}
