package com.uitmsapu.app;
public final class FarePolicyCheck {
    public static void main(String[] args) {
        if (FarePolicy.suggestedFare(0, 0, false) != 5.0) throw new AssertionError("car minimum");
        if (FarePolicy.suggestedFare(0, 0, true) != 4.0) throw new AssertionError("motorcycle minimum");
        if (FarePolicy.suggestedFare(10, 20, false) != 13.5) throw new AssertionError("car route");
        if (FarePolicy.suggestedFare(10, 20, true) != 11.0) throw new AssertionError("motorcycle route");
        if (FarePolicy.suggestedFare(10, 30, true) <= FarePolicy.suggestedFare(10, 20, true)) throw new AssertionError("traffic duration");
        System.out.println("Fare policy checks passed");
    }
}
