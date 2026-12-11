package lk.edupulse;

import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** Database access, access rules, statistics and risk scoring. */
@Service
public class School {
    public static final int PASS_MARK = 35;

    public record Risk(int score, String level, List<String> reasons) {}

    public record Period(int year, int term) {
        public String key() { return year + "-" + term; }
        public String label() { return year + " T" + term; }
    }

    private final NamedParameterJdbcTemplate db;

    public School(NamedParameterJdbcTemplate db) {
        this.db = db;
    }

    // ---- small query helpers: arguments are name, value pairs
    private static MapSqlParameterSource params(Object... pairs) {
        var p = new MapSqlParameterSource();
        for (int i = 0; i < pairs.length; i += 2) p.addValue((String) pairs[i], pairs[i + 1]);
        return p;
    }

    public List<Map<String, Object>> list(String sql, Object... pairs) {
        return db.queryForList(sql, params(pairs));
    }

    public int count(String sql, Object... pairs) {
        Integer n = db.queryForObject(sql, params(pairs), Integer.class);
        return n == null ? 0 : n;
    }

    public int run(String sql, Object... pairs) {
        return db.update(sql, params(pairs));
    }

    // ---- who may see what
    private static Authentication auth() {
        return SecurityContextHolder.getContext().getAuthentication();
    }

    public boolean principal() {
        return auth().getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_PRINCIPAL"));
    }

    public int userId() {
        return count("select id from app_user where username = :u", "u", auth().getName());
    }

    public static ResponseStatusException forbidden() {
        return new ResponseStatusException(HttpStatus.FORBIDDEN);
    }

    public List<Map<String, Object>> classes() {
        return list("""
                select c.*, 'Grade ' || grade || '-' || section as label from classroom c
                where :all or class_teacher_id = :me
                   or exists (select 1 from teaching t where t.class_id = c.id and t.teacher_id = :me)
                order by grade, section""", "all", principal(), "me", userId());
    }

    /** Class ids the user may see, optionally narrowed to one. Never empty, so IN (...) stays valid. */
    public List<Integer> classIds(Integer only) {
        var ids = classes().stream().map(c -> (Integer) c.get("id"))
                .filter(id -> only == null || id.equals(only)).toList();
        return ids.isEmpty() ? List.of(-1) : ids;
    }

    public boolean canEditMarks(int classId, int subjectId) {
        return principal() || count("""
                select count(*) from classroom c where c.id = :c and (c.class_teacher_id = :me or exists
                  (select 1 from teaching t where t.class_id = c.id and t.subject_id = :s and t.teacher_id = :me))""",
                "c", classId, "s", subjectId, "me", userId()) > 0;
    }

    public List<Period> periods() {
        var found = list("select distinct year, term from mark order by year, term").stream()
                .map(r -> new Period((Integer) r.get("year"), (Integer) r.get("term"))).toList();
        return found.isEmpty() ? List.of(new Period(java.time.LocalDate.now().getYear(), 1)) : found;
    }

    public Period period(String key) {
        var all = periods();
        return all.stream().filter(p -> p.key().equals(key)).findFirst().orElse(all.get(all.size() - 1));
    }

    // ---- analysis
    public static Risk risk(Double avg, int fails, Double attendance, Double change) {
        int score = 0;
        var why = new ArrayList<String>();
        if (avg != null && avg < 40) { score += 40; why.add("Very low average (%.0f)".formatted(avg)); }
        else if (avg != null && avg < 50) { score += 20; why.add("Low average (%.0f)".formatted(avg)); }
        if (fails >= 2) { score += 20; why.add(fails + " subjects below " + PASS_MARK); }
        if (attendance != null && attendance < 80) { score += 30; why.add("Poor attendance (%.0f%%)".formatted(attendance)); }
        else if (attendance != null && attendance < 88) { score += 10; why.add("Attendance slipping (%.0f%%)".formatted(attendance)); }
        if (change != null && change <= -8) { score += 20; why.add("Dropped %.0f marks since last term".formatted(-change)); }
        score = Math.min(score, 100);
        return new Risk(score, score >= 50 ? "High" : score >= 20 ? "Medium" : "Low", why);
    }

    private static Double num(Object o) {
        return o == null ? null : ((Number) o).doubleValue();
    }

    /** One summary row per student for the chosen term. */
    public List<Map<String, Object>> studentRows(List<Integer> classIds, Period p) {
        var all = periods();
        int at = all.indexOf(p);
        var prev = at > 0 ? all.get(at - 1) : new Period(0, 1);
        var rows = list("""
                with cur as (select student_id, avg(score) a, count(*) filter (where score < 35) f
                             from mark where year = :y and term = :t group by student_id),
                     prv as (select student_id, avg(score) a from mark where year = :py and term = :pt group by student_id),
                     att as (select student_id, 100.0 * count(*) filter (where present) / count(*) r
                             from attendance group by student_id)
                select s.*, 'Grade ' || c.grade || '-' || c.section as class_name,
                       cur.a::float8 as avg, coalesce(cur.f, 0)::int as fails,
                       (cur.a - prv.a)::float8 as change, att.r::float8 as attendance
                from student s join classroom c on c.id = s.class_id
                  left join cur on cur.student_id = s.id left join prv on prv.student_id = s.id
                  left join att on att.student_id = s.id
                where s.class_id in (:ids) order by c.grade, c.section, s.name""",
                "ids", classIds, "y", p.year(), "t", p.term(), "py", prev.year(), "pt", prev.term());
        for (var r : rows) {
            var k = risk(num(r.get("avg")), (Integer) r.get("fails"), num(r.get("attendance")), num(r.get("change")));
            r.put("score", k.score());
            r.put("level", k.level());
            r.put("reasons", String.join(", ", k.reasons()));
        }
        return rows;
    }

    /** Students with 3+ absences in a row, or under 80% over the last 30 marked days. */
    public List<Map<String, Object>> absenceWatch(List<Integer> classIds) {
        return list("""
                with days as (select distinct day from attendance order by day desc limit 30),
                     r as (select a.student_id, a.present,
                                  row_number() over (partition by a.student_id order by a.day desc) n
                           from attendance a join days using (day)),
                     x as (select student_id, coalesce(min(n) filter (where present) - 1, count(*))::int streak,
                                  (100.0 * count(*) filter (where present) / count(*))::float8 rate
                           from r group by student_id)
                select s.id, s.name, s.guardian_phone, 'Grade ' || c.grade || '-' || c.section as class_name,
                       x.streak, x.rate
                from x join student s on s.id = x.student_id join classroom c on c.id = s.class_id
                where s.class_id in (:ids) and (x.streak >= 3 or x.rate < 80)
                order by x.streak desc, x.rate""", "ids", classIds);
    }

    /** Chance (%) of averaging below 40 next term: logistic regression on the school's consecutive terms. */
    public Map<Integer, Integer> predictions() {
        var rows = list("""
                with t as (select student_id, year, term, avg(score)::float8 a from mark group by 1, 2, 3),
                     att as (select student_id, (100.0 * count(*) filter (where present) / count(*))::float8 r
                             from attendance group by 1)
                select t.student_id, t.a, coalesce(att.r, 90) r,
                       lead(t.a) over (partition by t.student_id order by year, term) nxt
                from t left join att using (student_id) order by t.student_id, year, term""");
        var train = rows.stream().filter(r -> r.get("nxt") != null).toList();
        long positive = train.stream().filter(r -> num(r.get("nxt")) < 40).count();
        var result = new HashMap<Integer, Integer>();
        if (train.size() < 50 || positive == 0 || positive == train.size()) return result;
        double b = 0, w1 = 0, w2 = 0;
        for (int step = 0; step < 3000; step++) {
            double gb = 0, g1 = 0, g2 = 0;
            for (var r : train) {
                double x1 = (num(r.get("a")) - 55) / 15, x2 = (num(r.get("r")) - 90) / 8;
                double err = sigmoid(b + w1 * x1 + w2 * x2) - (num(r.get("nxt")) < 40 ? 1 : 0);
                gb += err; g1 += err * x1; g2 += err * x2;
            }
            b -= 0.5 * gb / train.size();
            w1 -= 0.5 * g1 / train.size();
            w2 -= 0.5 * g2 / train.size();
        }
        for (var r : rows) { // rows are ordered, so the latest term wins
            double x1 = (num(r.get("a")) - 55) / 15, x2 = (num(r.get("r")) - 90) / 8;
            result.put((Integer) r.get("student_id"), (int) Math.round(100 * sigmoid(b + w1 * x1 + w2 * x2)));
        }
        return result;
    }

    private static double sigmoid(double z) {
        return 1 / (1 + Math.exp(-z));
    }
}
