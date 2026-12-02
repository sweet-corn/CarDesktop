package com.cardesk.home;

final class ClimateValues {
    private ClimateValues() { }
    static int toggle(int value) {
        if (value != 0 && value != 1) throw new IllegalStateException("空调状态未知，未发送指令");
        return 1 - value;
    }
    static void requireOn(int power) {
        if (power != 1) throw new IllegalStateException("空调未开启，未发送指令");
    }
    static int celsiusStep(int unit, int current, int step) {
        if (unit != 1 || current < 17 || current > 33 || (step != 1 && step != -1))
            throw new IllegalStateException("温标或温度未确认，请用原生空调设置");
        int target = current + step;
        if (target < 17 || target > 33) throw new IllegalStateException("已到可调温度边界");
        return target;
    }
}
