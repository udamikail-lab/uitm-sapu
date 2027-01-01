package com.uitmsapu.app;

import java.util.Map;
import java.util.HashMap;

final class UiTMCatalog {
    static final String[] CAMPUSES = {"Select campus",
            "Shah Alam",
            "Arau",
            "Merbok",
            "Permatang Pauh",
            "Bertam",
            "Seri Iskandar",
            "Tapah",
            "Machang",
            "Kota Bharu",
            "Dungun",
            "Kuala Terengganu",
            "Bukit Besi",
            "Jengka",
            "Raub",
            "Kuala Pilah",
            "Seremban 3",
            "Rembau",
            "Puncak Alam",
            "Puncak Perdana",
            "Seksyen 17",
            "Jalan Othman",
            "Sungai Buloh",
            "Dengkil",
            "Selayang",
            "Lendu (Alor Gajah)",
            "Bandaraya Melaka",
            "Jasin",
            "Segamat",
            "Pasir Gudang",
            "Kota Kinabalu",
            "Tawau",
            "Kota Samarahan",
            "Samarahan 2",
            "Mukah"
    };

    private static final Map<String, String[]> BY_CAMPUS = new HashMap<>();
    static {
        BY_CAMPUS.put("Shah Alam", new String[]{"Academy of Contemporary Islamic Studies", "Academy of Language Studies", "Accountancy", "Applied Sciences", "Art and Design", "Built Environment", "Business and Management", "Chemical Engineering", "Civil Engineering", "Communication and Media Studies", "Computer and Mathematical Sciences", "Electrical Engineering", "Law", "Mechanical Engineering", "Music", "Sport Science and Recreation"});
        BY_CAMPUS.put("Arau", new String[]{"Accountancy", "Applied Sciences", "Built Environment", "Business and Management", "Computer and Mathematical Sciences", "Plantation and Agrotechnology", "Pre-Diploma Studies", "Sport Science and Recreation"});
        BY_CAMPUS.put("Merbok", new String[]{"Accountancy", "Administrative Science and Policy Studies", "Art and Design", "Business and Management", "Computer and Mathematical Sciences", "Information Science", "Pre-Diploma Studies"});
        BY_CAMPUS.put("Permatang Pauh", new String[]{"Chemical Engineering", "Civil Engineering", "Electrical Engineering", "Hotel and Tourism Management", "Mechanical Engineering", "Pre-Diploma Studies"});
        BY_CAMPUS.put("Bertam", new String[]{"Health Sciences", "Pharmacy"});
        BY_CAMPUS.put("Seri Iskandar", new String[]{"Academy of Language Studies", "Art and Design", "Built Environment", "Pre-Diploma Studies"});
        BY_CAMPUS.put("Tapah", new String[]{"Accountancy", "Applied Sciences", "Computer and Mathematical Sciences"});
        BY_CAMPUS.put("Machang", new String[]{"Academy of Contemporary Islamic Studies", "Accountancy", "Administrative Science and Policy Studies", "Art and Design", "Business and Management", "Computer and Mathematical Sciences", "Information Science", "Pre-Diploma Studies"});
        BY_CAMPUS.put("Kota Bharu", new String[]{"Business and Management", "Computer and Mathematical Sciences"});
        BY_CAMPUS.put("Dungun", new String[]{"Academy of Contemporary Islamic Studies", "Accountancy", "Business and Management", "Electrical Engineering", "Hotel and Tourism Management", "Pre-Diploma Studies"});
        BY_CAMPUS.put("Kuala Terengganu", new String[]{"Computer and Mathematical Sciences"});
        BY_CAMPUS.put("Bukit Besi", new String[]{"Applied Sciences", "Chemical Engineering", "Mechanical Engineering", "Pre-Diploma Studies"});
        BY_CAMPUS.put("Jengka", new String[]{"Accountancy", "Applied Sciences", "Business and Management", "Civil Engineering", "Plantation and Agrotechnology", "Pre-Diploma Studies", "Sport Science and Recreation"});
        BY_CAMPUS.put("Raub", new String[]{"Administrative Science and Policy Studies", "Business and Management", "Computer and Mathematical Sciences"});
        BY_CAMPUS.put("Kuala Pilah", new String[]{"Academy of Contemporary Islamic Studies", "Applied Sciences", "Pre-Diploma Studies"});
        BY_CAMPUS.put("Seremban 3", new String[]{"Administrative Science and Policy Studies", "Computer and Mathematical Sciences", "Sport Science and Recreation"});
        BY_CAMPUS.put("Rembau", new String[]{"Business and Management", "Communication and Media Studies", "Information Science"});
        BY_CAMPUS.put("Puncak Alam", new String[]{"Accountancy", "Art and Design", "Built Environment", "Business and Management", "Education", "Health Sciences", "Hotel and Tourism Management", "Pharmacy", "Pre-Diploma Studies", "Sport Science and Recreation"});
        BY_CAMPUS.put("Puncak Perdana", new String[]{"Film, Theatre and Animation", "Information Science"});
        BY_CAMPUS.put("Seksyen 17", new String[]{"Music"});
        BY_CAMPUS.put("Jalan Othman", new String[]{"Art and Design"});
        BY_CAMPUS.put("Sungai Buloh", new String[]{"Dentistry", "Medicine"});
        BY_CAMPUS.put("Dengkil", new String[]{"Foundation Centre"});
        BY_CAMPUS.put("Selayang", new String[]{"Medicine"});
        BY_CAMPUS.put("Lendu (Alor Gajah)", new String[]{"Academy of Contemporary Islamic Studies", "Academy of Language Studies", "Accountancy", "Art and Design", "Business and Management", "Communication and Media Studies", "Hotel and Tourism Management", "Pre-Diploma Studies"});
        BY_CAMPUS.put("Bandaraya Melaka", new String[]{"Business and Management", "Hotel and Tourism Management"});
        BY_CAMPUS.put("Jasin", new String[]{"Computer and Mathematical Sciences", "Plantation and Agrotechnology"});
        BY_CAMPUS.put("Segamat", new String[]{"Academy of Contemporary Islamic Studies", "Academy of Language Studies", "Accountancy", "Business and Management", "Computer and Mathematical Sciences", "Information Science", "Pre-Diploma Studies"});
        BY_CAMPUS.put("Pasir Gudang", new String[]{"Business and Management", "Chemical Engineering", "Civil Engineering", "Electrical Engineering", "Mechanical Engineering", "Pre-Diploma Studies"});
        BY_CAMPUS.put("Kota Kinabalu", new String[]{"Accountancy", "Administrative Science and Policy Studies", "Applied Sciences", "Business and Management", "Computer and Mathematical Sciences", "Hotel and Tourism Management", "Plantation and Agrotechnology", "Pre-Diploma Studies"});
        BY_CAMPUS.put("Tawau", new String[]{"Pre-Diploma Studies"});
        BY_CAMPUS.put("Kota Samarahan", new String[]{"Accountancy", "Art and Design", "Built Environment", "Business and Management", "Chemical Engineering", "Electrical Engineering", "Health Sciences", "Information Science", "Plantation and Agrotechnology", "Sport Science and Recreation"});
        BY_CAMPUS.put("Samarahan 2", new String[]{"Academy of Contemporary Islamic Studies", "Administrative Science and Policy Studies", "Applied Sciences", "Business and Management", "Civil Engineering", "Computer and Mathematical Sciences", "Hotel and Tourism Management"});
        BY_CAMPUS.put("Mukah", new String[]{"Business and Management", "Plantation and Agrotechnology", "Pre-Diploma Studies"});
    }

    static String[] facultiesFor(String campus) {
        String[] values = BY_CAMPUS.get(campus);
        if (values == null) return new String[]{"Select faculty"};
        String[] result = new String[values.length + 1];
        result[0] = "Select faculty";
        System.arraycopy(values, 0, result, 1, values.length);
        return result;
    }

    static String savedFacultyFor(String campus, String saved) {
        if (saved == null) return null;
        String match = null;
        for (String option : facultiesFor(campus)) {
            if (option.equals(saved)) return option;
            boolean legacy = ("Computing, Informatics and Mathematics".equals(saved)
                    && ("Computer and Mathematical Sciences".equals(option) || "Information Science".equals(option)))
                    || ("Information Management".equals(saved) && "Information Science".equals(option))
                    || ("Engineering".equals(saved) && option.endsWith(" Engineering"))
                    || ("Creative Arts".equals(saved) && ("Art and Design".equals(option)
                    || "Film, Theatre and Animation".equals(option) || "Music".equals(option)));
            if (legacy) {
                if (match != null) return null;
                match = option;
            }
        }
        return match;
    }

    private UiTMCatalog() {}
}
