package app.lad.android;

import java.util.*;

final class Patterns {
    static final int MIN = 14;
    private static final String[] LABELS = {"Сон", "Настрій", "Фізична енергія", "Розумова енергія",
        "Виконані завдання", "Час фокусу", "Час екрана", "Частка завдань до полудня", "Виконання звичок"};
    record Match(String left, String right, int count, double rho) {}
    final List<Match> matches = new ArrayList<>();
    int maxPairs;

    Patterns(LadAnalytics source) {
        List<double[]> rows = new ArrayList<>();
        for (var day : source.days.headMap(source.today).values()) {
            var b = day.balance;
            final double missing = Double.NaN;
            rows.add(new double[]{b.sleep() < 0 ? missing : b.sleep(), valid(b.mood()), valid(b.physical()),
                valid(b.mental()), valid(day.completed), valid(day.seconds), day.usage == null ? missing : day.usage.screen,
                day.completed == 0 ? missing : (double)day.morning / day.completed,
                day.checked > 0 && day.checked == day.planned ? (double)day.done / day.planned : missing});
        }
        for (int i = 0; i < LABELS.length; i++) for (int j = i + 1; j < LABELS.length; j++) {
            if (i == 4 && j == 7) continue; // The morning proportion already uses the task count.
            double[] x = new double[rows.size()], y = new double[rows.size()];
            int n = 0;
            for (double[] row : rows) {
                if (!Double.isFinite(row[i]) || !Double.isFinite(row[j])) continue;
                x[n] = row[i];
                y[n++] = row[j];
            }
            maxPairs = Math.max(maxPairs, n);
            if (n < MIN) continue;
            double r = rho(x, y, 0, n);
            if (!(Math.abs(r) >= .7)) continue;
            // Require consistent direction in both chronological halves, not one outlier or week.
            double sign = Math.signum(r);
            if (rho(x, y, 0, n / 2) * sign >= .35 && rho(x, y, n / 2, n) * sign >= .35)
                matches.add(new Match(LABELS[i], LABELS[j], n, r));
        }
        matches.sort(Comparator.comparingDouble(m -> -Math.abs(m.rho)));
    }

    private static double valid(long value) { return value > 0 ? value : Double.NaN; }

    static double rho(double[] a, double[] b, int from, int until) {
        double xx = 0, yy = 0, xy = 0;
        for (int i = from; i < until; i++) {
            double x = rank(a, i, from, until), y = rank(b, i, from, until);
            xx += x*x;
            yy += y*y;
            xy += x*y;
        }
        return xx == 0 || yy == 0 ? Double.NaN : xy / Math.sqrt(xx * yy);
    }

    // Twice the centered mean rank, including ties. At most 42 observations.
    private static int rank(double[] values, int i, int from, int until) {
        int rank = 0;
        for (int j = from; j < until; j++) rank += Double.compare(values[i], values[j]);
        return rank;
    }
}
