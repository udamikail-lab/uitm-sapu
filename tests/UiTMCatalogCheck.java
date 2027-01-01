package com.uitmsapu.app;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

public final class UiTMCatalogCheck {
    public static void main(String[] args) {
        String[] tapah = UiTMCatalog.facultiesFor("Tapah");
        String[] expected = {"Select faculty", "Accountancy", "Applied Sciences", "Computer and Mathematical Sciences"};
        if (!Arrays.equals(tapah, expected)) throw new AssertionError("Tapah faculties");
        tapah[1] = "Changed";
        if (!Arrays.equals(UiTMCatalog.facultiesFor("Tapah"), expected)) throw new AssertionError("Mutable catalogue");
        for (String campus : UiTMCatalog.CAMPUSES) {
            String[] faculties = UiTMCatalog.facultiesFor(campus);
            if (!"Select faculty".equals(faculties[0])) throw new AssertionError(campus);
            if (!"Select campus".equals(campus) && faculties.length < 2) throw new AssertionError("Missing " + campus);
            Set<String> unique = new HashSet<>(Arrays.asList(faculties));
            if (unique.size() != faculties.length) throw new AssertionError("Duplicates for " + campus);
        }
        if (UiTMCatalog.facultiesFor("Unknown campus").length != 1) throw new AssertionError("Unknown campus");
        if (!"Computer and Mathematical Sciences".equals(UiTMCatalog.savedFacultyFor("Tapah", "Computing, Informatics and Mathematics")))
            throw new AssertionError("Legacy Tapah faculty");
        if (UiTMCatalog.savedFacultyFor("Machang", "Computing, Informatics and Mathematics") != null)
            throw new AssertionError("Ambiguous legacy faculty must be selected again");
        if (Arrays.asList(UiTMCatalog.facultiesFor("Tapah")).contains("Dentistry")) throw new AssertionError("Campus leak");
        System.out.println("UiTM campus catalogue checks passed");
    }
}
