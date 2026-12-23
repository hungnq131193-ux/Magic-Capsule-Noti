package com.horigin.app.sources;

import java.time.LocalDate;

/** Vietnamese lunar calendar (astronomical method, UTC+7). Same code as in our Lịch Âm app. */
public final class Lunar {
    private Lunar() {}

    public static final class LDate {
        public final int day, month, year;
        public final boolean leap;
        LDate(int d, int m, int y, boolean l) { day = d; month = m; year = y; leap = l; }
    }

    private static final double TZ = 7.0;
    private static final double PI = Math.PI;
    public static LDate of(LocalDate d) {
        return convert(d.getDayOfMonth(), d.getMonthValue(), d.getYear());
    }

    static int jd(int dd, int mm, int yy) {
        int a = (14 - mm) / 12;
        int y = yy + 4800 - a;
        int m = mm + 12 * a - 3;
        int j = dd + (153 * m + 2) / 5 + 365 * y + y / 4 - y / 100 + y / 400 - 32045;
        if (j < 2299161) j = dd + (153 * m + 2) / 5 + 365 * y + y / 4 - 32083;
        return j;
    }

    static double newMoonJd(int k) {
        double T = k / 1236.85, T2 = T * T, T3 = T2 * T, dr = PI / 180;
        double jd1 = 2415020.75933 + 29.53058868 * k + 0.0001178 * T2 - 0.000000155 * T3;
        jd1 += 0.00033 * Math.sin((166.56 + 132.87 * T - 0.009173 * T2) * dr);
        double M = 359.2242 + 29.10535608 * k - 0.0000333 * T2 - 0.00000347 * T3;
        double Mpr = 306.0253 + 385.81691806 * k + 0.0107306 * T2 + 0.00001236 * T3;
        double F = 21.2964 + 390.67050646 * k - 0.0016528 * T2 - 0.00000239 * T3;
        double C1 = (0.1734 - 0.000393 * T) * Math.sin(M * dr) + 0.0021 * Math.sin(2 * dr * M);
        C1 = C1 - 0.4068 * Math.sin(Mpr * dr) + 0.0161 * Math.sin(dr * 2 * Mpr);
        C1 = C1 - 0.0004 * Math.sin(dr * 3 * Mpr);
        C1 = C1 + 0.0104 * Math.sin(dr * 2 * F) - 0.0051 * Math.sin(dr * (M + Mpr));
        C1 = C1 - 0.0074 * Math.sin(dr * (M - Mpr)) + 0.0004 * Math.sin(dr * (2 * F + M));
        C1 = C1 - 0.0004 * Math.sin(dr * (2 * F - M)) - 0.0006 * Math.sin(dr * (2 * F + Mpr));
        C1 = C1 + 0.0010 * Math.sin(dr * (2 * F - Mpr)) + 0.0005 * Math.sin(dr * (2 * Mpr + M));
        double dT;
        if (T < -11) dT = 0.001 + 0.000839 * T + 0.0002261 * T2 - 0.00000845 * T3 - 0.000000081 * T * T3;
        else dT = -0.000278 + 0.000265 * T + 0.000262 * T2;
        return jd1 + C1 - dT;
    }

    static int newMoonDay(int k) { return (int) Math.floor(newMoonJd(k) + 0.5 + TZ / 24); }

    /** Sun longitude in radians [0, 2pi). */
    static double sunLong(double jdn) {
        double T = (jdn - 2451545.0) / 36525, T2 = T * T, dr = PI / 180;
        double M = 357.52910 + 35999.05030 * T - 0.0001559 * T2 - 0.00000048 * T * T2;
        double L0 = 280.46645 + 36000.76983 * T + 0.0003032 * T2;
        double DL = (1.914600 - 0.004817 * T - 0.000014 * T2) * Math.sin(dr * M);
        DL += (0.019993 - 0.000101 * T) * Math.sin(dr * 2 * M) + 0.000290 * Math.sin(dr * 3 * M);
        double L = (L0 + DL) * dr;
        return L - PI * 2 * Math.floor(L / (PI * 2));
    }

    static int sunSector12(int dayNumber) { return (int) Math.floor(sunLong(dayNumber - 0.5 - TZ / 24) / PI * 6); }

    static int month11(int yy) {
        int off = jd(31, 12, yy) - 2415021;
        int k = (int) Math.floor(off / 29.530588853);
        int nm = newMoonDay(k);
        return sunSector12(nm) >= 9 ? newMoonDay(k - 1) : nm;
    }

    static int leapOffset(int a11) {
        int k = (int) Math.floor((a11 - 2415021.076998695) / 29.530588853 + 0.5);
        int last, i = 1;
        int arc = sunSector12(newMoonDay(k + i));
        do {
            last = arc;
            i++;
            arc = sunSector12(newMoonDay(k + i));
        } while (arc != last && i < 14);
        return i - 1;
    }

    static LDate convert(int dd, int mm, int yy) {
        int dayNumber = jd(dd, mm, yy);
        int k = (int) Math.floor((dayNumber - 2415021.076998695) / 29.530588853);
        int monthStart = newMoonDay(k + 1);
        if (monthStart > dayNumber) monthStart = newMoonDay(k);
        int a11 = month11(yy), b11;
        int lYear;
        if (a11 >= monthStart) { lYear = yy; b11 = a11; a11 = month11(yy - 1); }
        else { lYear = yy + 1; b11 = month11(yy + 1); }
        int lDay = dayNumber - monthStart + 1;
        int diff = (int) Math.floor((monthStart - a11) / 29.0);
        boolean leap = false;
        int lMonth = diff + 11;
        if (b11 - a11 > 365) {
            int ld = leapOffset(a11);
            if (diff >= ld) {
                lMonth = diff + 10;
                if (diff == ld) leap = true;
            }
        }
        if (lMonth > 12) lMonth -= 12;
        if (lMonth >= 11 && diff < 4) lYear -= 1;
        return new LDate(lDay, lMonth, lYear, leap);
    }
}
