"""Build the Android campus catalogue from UiTM's 2026 admission matrices.

Run with Python and PyMuPDF, passing the directory containing the three PDFs
downloaded from the official links below. The generated Java file is checked in.
"""
import argparse
import re
from pathlib import Path

import pymupdf

SOURCES = (
    "https://mediaserveroa.uitm.edu.my/prod/bpp_syarat/syarat/UITM-TABURAN-DIPLOMA.pdf",
    "https://mediaserveroa.uitm.edu.my/prod/bpp_syarat/syarat/UITM-TABURAN-SARJANA-MUDA.pdf",
    "https://mediaserveroa.uitm.edu.my/prod/bpp_syarat/syarat/UITM-TABURAN-PRA-DIPLOMA.pdf",
)

FACULTIES = {
    "PUSAT ASASI": "Foundation Centre",
    "FAKULTI PERAKAUNAN": "Accountancy",
    "FAKULTI SENI LUKIS DAN SENI REKA": "Art and Design",
    "FAKULTI PENGURUSAN PERNIAGAAN": "Business and Management",
    "FAKULTI PENGURUSAN DAN PERNIAGAAN": "Business and Management",
    "FAKULTI ALAM BINA": "Built Environment",
    "FAKULTI KOMUNIKASI DAN PENGAJIAN MEDIA": "Communication and Media Studies",
    "FAKULTI SAINS KOMPUTER DAN MATEMATIK": "Computer and Mathematical Sciences",
    "FAKULTI PERGIGIAN": "Dentistry",
    "FAKULTI PENDIDIKAN": "Education",
    "FAKULTI KEJURUTERAAN AWAM": "Civil Engineering",
    "FAKULTI KEJURUTERAAN ELEKTRIK": "Electrical Engineering",
    "FAKULTI KEJURUTERAAN KIMIA": "Chemical Engineering",
    "FAKULTI KEJURUTERAAN MEKANIKAL": "Mechanical Engineering",
    "FAKULTI FARMASI": "Pharmacy",
    "FAKULTI FILEM, TEATER DAN ANIMASI": "Film, Theatre and Animation",
    "FAKULTI FILEM TEATER DAN ANIMASI": "Film, Theatre and Animation",
    "FAKULTI MUZIK": "Music",
    "FAKULTI PENGURUSAN HOTEL DAN PELANCONGAN": "Hotel and Tourism Management",
    "FAKULTI PERLADANGAN DAN AGROTEKNOLOGI": "Plantation and Agrotechnology",
    "FAKULTI PERUBATAN": "Medicine",
    "FAKULTI SAINS GUNAAN": "Applied Sciences",
    "FAKULTI SAINS KESIHATAN": "Health Sciences",
    "FAKULTI SAINS MAKLUMAT": "Information Science",
    "FAKULTI SAINS PENTADBIRAN DAN PENGAJIAN POLISI": "Administrative Science and Policy Studies",
    "FAKULTI SAINS SUKAN DAN REKREASI": "Sport Science and Recreation",
    "FAKULTI UNDANG-UNDANG": "Law",
    "AKADEMI PENGAJIAN BAHASA": "Academy of Language Studies",
    "AKADEMI PENGAJIAN ISLAM KONTEMPORARI": "Academy of Contemporary Islamic Studies",
}

# UiTM's campus codes, as printed in the matrices. Existing app names are kept.
CAMPUSES = {
    "A": "Seri Iskandar", "A4": "Tapah", "B": "Shah Alam", "B8": "Puncak Alam",
    "B9": "Puncak Perdana", "B10": "Dengkil", "B11": "Sungai Buloh",
    "C": "Jengka", "C3": "Raub", "D": "Machang", "D2": "Kota Bharu",
    "J": "Segamat", "J4": "Pasir Gudang", "K": "Merbok", "M": "Lendu (Alor Gajah)",
    "M1": "Bandaraya Melaka", "M3": "Jasin", "N3": "Kuala Pilah", "N4": "Seremban 3",
    "N5": "Rembau", "P2": "Bertam", "P4": "Permatang Pauh", "Q": "Kota Samarahan",
    "Q5": "Samarahan 2", "Q6": "Mukah", "R": "Arau", "S": "Kota Kinabalu",
    "S2": "Tawau", "T": "Dungun", "T4": "Bukit Besi", "T5": "Kuala Terengganu",
}

ORDER = [
    "Shah Alam", "Arau", "Merbok", "Permatang Pauh", "Bertam", "Seri Iskandar", "Tapah",
    "Machang", "Kota Bharu", "Dungun", "Kuala Terengganu", "Bukit Besi", "Jengka", "Raub",
    "Kuala Pilah", "Seremban 3", "Rembau", "Puncak Alam", "Puncak Perdana", "Seksyen 17",
    "Jalan Othman", "Sungai Buloh", "Dengkil", "Selayang", "Lendu (Alor Gajah)",
    "Bandaraya Melaka", "Jasin", "Segamat", "Pasir Gudang", "Kota Kinabalu", "Tawau",
    "Kota Samarahan", "Samarahan 2", "Mukah",
]

# These satellite sites are outside the diploma/degree campus-code legend.
SUPPLEMENTAL = {
    "Shah Alam": {"Accountancy", "Business and Management"},
    "Seksyen 17": {"Music"},
    "Jalan Othman": {"Art and Design"},
    "Selayang": {"Medicine"},
}


def read_matrix(paths):
    """Collect faculty offerings from program rows and validate campus counts."""
    offerings = {code: set() for code in CAMPUSES}
    rows = 0
    for path in paths:
        faculty = None
        with pymupdf.open(path) as document:
            for page in document:
                for line in page.get_text(sort=True).splitlines():
                    heading = line.strip()
                    if heading in FACULTIES:
                        faculty = FACULTIES[heading]
                        continue
                    if re.match(r"^(FAKULTI|AKADEMI|PUSAT)\b", heading):
                        raise ValueError(f"Unknown heading {heading!r}")
                    row = re.match(r"^\d+\s+UE\d+\s+([A-Z]{2,4}\d{3})\s+(.+)$", heading)
                    if not row:
                        continue
                    parts = re.split(r"\s{2,}", row.group(2))
                    count_at = next((i for i in range(1, len(parts)) if parts[i].isdigit()), None)
                    if faculty is None or count_at is None:
                        raise ValueError(f"Unassigned program row {heading!r}")
                    count = int(parts[count_at])
                    # A wrapped program title can appear after the campus cells
                    # in PDF reading order. Only campus legend codes count.
                    tail = " ".join(parts[count_at + 1:]).split()
                    codes = [code for code in tail if code in CAMPUSES]
                    if not codes:
                        raise ValueError(f"No campus codes in {heading!r}")
                    if len(codes) != count:
                        print(f"Review source count {count} against {codes!r} for {row.group(1)}")
                    for code in codes:
                        offerings[code].add(faculty)
                    rows += 1
    if rows < 100:
        raise ValueError(f"Unexpectedly few program rows {rows}")
    return offerings


def read_pre_diploma(path):
    """Identify campuses offering centrally managed pre-diploma programmes."""
    codes = set()
    with pymupdf.open(path) as document:
        for page in document:
            for line in page.get_text(sort=True).splitlines():
                if not re.match(r"^\d+\s+[A-Z]{2}\d{3}\s+PRA DIPLOMA", line.strip()):
                    continue
                parts = re.split(r"\s{2,}", line.strip())
                count_at = next((i for i in range(2, len(parts)) if parts[i].isdigit()), None)
                if count_at is None:
                    raise ValueError(f"Missing campus count in {line!r}")
                codes.update(code for code in " ".join(parts[count_at + 1:]).split() if code in CAMPUSES)
    return codes


def write_catalog(offerings, pre_diploma, output):
    """Write the Java catalogue while retaining the existing campus names and order."""
    by_name = {name: set(offerings[code]) for code, name in CAMPUSES.items()}
    for code in pre_diploma:
        by_name[CAMPUSES[code]].add("Pre-Diploma Studies")
    for name, faculties in SUPPLEMENTAL.items():
        by_name.setdefault(name, set()).update(faculties)
    lines = [
        "package com.uitmsapu.app;", "", "import java.util.Map;",
        "import java.util.HashMap;", "", "final class UiTMCatalog {",
        '    static final String[] CAMPUSES = {"Select campus",',
    ]
    lines.extend(f'            "{name}"{"," if i < len(ORDER) - 1 else ""}' for i, name in enumerate(ORDER))
    lines.extend(['    };', '', '    private static final Map<String, String[]> BY_CAMPUS = new HashMap<>();', '    static {'])
    for name in ORDER:
        values = sorted(by_name.get(name, set()))
        if values:
            items = ", ".join(f'"{value}"' for value in values)
            lines.append(f'        BY_CAMPUS.put("{name}", new String[]{{{items}}});')
    lines.extend([
        '    }', '', '    static String[] facultiesFor(String campus) {',
        '        String[] values = BY_CAMPUS.get(campus);',
        '        if (values == null) return new String[]{"Select faculty"};',
        '        String[] result = new String[values.length + 1];',
        '        result[0] = "Select faculty";',
        '        System.arraycopy(values, 0, result, 1, values.length);',
        '        return result;', '    }', '',
        '    static String savedFacultyFor(String campus, String saved) {',
        '        if (saved == null) return null;',
        '        String match = null;',
        '        for (String option : facultiesFor(campus)) {',
        '            if (option.equals(saved)) return option;',
        '            boolean legacy = ("Computing, Informatics and Mathematics".equals(saved)',
        '                    && ("Computer and Mathematical Sciences".equals(option) || "Information Science".equals(option)))',
        '                    || ("Information Management".equals(saved) && "Information Science".equals(option))',
        '                    || ("Engineering".equals(saved) && option.endsWith(" Engineering"))',
        '                    || ("Creative Arts".equals(saved) && ("Art and Design".equals(option)',
        '                    || "Film, Theatre and Animation".equals(option) || "Music".equals(option)));',
        '            if (legacy) {',
        '                if (match != null) return null;',
        '                match = option;',
        '            }',
        '        }',
        '        return match;', '    }', '', '    private UiTMCatalog() {}', '}', '',
    ])
    output.write_text("\n".join(lines), encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("pdf_directory", type=Path)
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    paths = [args.pdf_directory / f"uitm-taburan-{name}.pdf" for name in ("DIPLOMA", "SARJANA-MUDA")]
    offerings = read_matrix(paths)
    pre_diploma = read_pre_diploma(args.pdf_directory / "uitm-taburan-PRA-DIPLOMA.pdf")
    if args.output:
        write_catalog(offerings, pre_diploma, args.output)
    else:
        for code, campus in CAMPUSES.items():
            print(f"{code} {campus}: {', '.join(sorted(offerings[code])) or 'NO INTAKE ROWS'}")
        print(f"Pre-Diploma campuses: {sorted(pre_diploma)}")


if __name__ == "__main__":
    main()
