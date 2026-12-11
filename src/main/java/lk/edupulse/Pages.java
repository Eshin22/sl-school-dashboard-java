package lk.edupulse;

import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Dashboard and analysis pages. */
@Controller
public class Pages {
    private final School school;
    private final PasswordEncoder encoder;

    public Pages(School school, PasswordEncoder encoder) {
        this.school = school;
        this.encoder = encoder;
    }

    /** Term and class filter shared by the analysis pages. */
    private List<Integer> filters(Model m, String period, Integer classId) {
        m.addAttribute("periods", school.periods());
        m.addAttribute("period", school.period(period));
        m.addAttribute("classes", school.classes());
        m.addAttribute("classId", classId);
        return school.classIds(classId);
    }

    private static Map<String, Object> series(List<Map<String, Object>> rows) {
        return Map.of("labels", rows.stream().map(r -> r.get("label")).toList(),
                "data", rows.stream().map(r -> r.get("value")).toList());
    }

    private static Double mean(List<Map<String, Object>> rows, String key) {
        var avg = rows.stream().map(r -> (Double) r.get(key)).filter(Objects::nonNull)
                .mapToDouble(Double::doubleValue).average();
        return avg.isPresent() ? Math.round(avg.getAsDouble() * 10) / 10.0 : null;
    }

    @GetMapping("/login")
    String login() {
        return "login";
    }

    @GetMapping("/")
    String dashboard(@RequestParam(required = false) String period,
                     @RequestParam(name = "class", required = false) Integer classId, Model m) {
        var ids = filters(m, period, classId);
        var p = school.period(period);
        var rows = school.studentRows(ids, p);
        Object[] a = {"ids", ids, "y", p.year(), "t", p.term()};
        String from = " from mark m join student s on s.id = m.student_id join classroom c on c.id = s.class_id"
                + " join subject j on j.id = m.subject_id where s.class_id in (:ids)";
        String term = from + " and m.year = :y and m.term = :t";
        String value = "round(avg(score), 1)::float8 as value";

        var charts = new LinkedHashMap<String, Object>();
        charts.put("subject", series(school.list("select j.name as label, " + value + term + " group by j.name order by j.name", a)));
        charts.put("trend", series(school.list("select year || ' T' || term as label, " + value + from + " group by year, term order by year, term", a)));
        charts.put("grade", series(school.list("select 'Grade ' || grade as label, " + value + term + " group by grade order by grade", a)));
        charts.put("letters", series(school.list("""
                select l.label, count(x.score)::int as value
                from (values ('A', 75, 101), ('B', 65, 75), ('C', 50, 65), ('S', 35, 50), ('W', 0, 35)) l(label, lo, hi)
                left join (select score %s) x on x.score >= l.lo and x.score < l.hi
                group by l.label, l.lo order by l.lo desc""".formatted(term), a)));
        charts.put("months", series(school.list("""
                select to_char(date_trunc('month', day), 'Mon YYYY') as label,
                       round(100.0 * count(*) filter (where present) / count(*), 1)::float8 as value
                from attendance a join student s on s.id = a.student_id
                where s.class_id in (:ids) group by date_trunc('month', day) order by date_trunc('month', day)""", a)));
        charts.put("gender", series(school.list("select case gender when 'M' then 'Boys' else 'Girls' end as label, " + value + term + " group by gender order by gender", a)));
        charts.put("ranking", series(school.list("select grade || '-' || section as label, " + value + term + " group by grade, section order by 2 desc", a)));
        charts.put("risk", Map.of("labels", List.of("Low", "Medium", "High"), "data",
                List.of("Low", "Medium", "High").stream()
                        .map(l -> rows.stream().filter(r -> l.equals(r.get("level"))).count()).toList()));
        m.addAttribute("charts", charts);

        var actions = new ArrayList<Map<String, Object>>();
        actions.add(Map.of("url", "/watch", "label", "On dropout watch", "n", school.absenceWatch(ids).size()));
        actions.add(Map.of("url", "/students", "label", "Open follow-ups", "n", school.count(
                "select count(*) from intervention i join student s on s.id = i.student_id where not done and s.class_id in (:ids)", a)));
        actions.add(Map.of("url", "/issues", "label", "Urgent facility issues", "n",
                school.count("select count(*) from issue where urgent and not resolved")));
        actions.add(Map.of("url", "/closures", "label", "Lost days to recover", "n",
                school.count("select count(*) from closure where not recovered")));
        if (school.principal())
            actions.add(Map.of("url", "/staffing", "label", "Subjects without teacher", "n", school.count(
                    "select (select count(*) from classroom) * (select count(*) from subject) - (select count(*) from teaching)")));
        m.addAttribute("actions", actions);

        m.addAttribute("total", rows.size());
        m.addAttribute("avg", mean(rows, "avg"));
        m.addAttribute("attendance", mean(rows, "attendance"));
        m.addAttribute("passRate", school.list("select round(100.0 * count(*) filter (where score >= 35) / nullif(count(*), 0), 1) as v" + term, a).get(0).get("v"));
        m.addAttribute("high", rows.stream().filter(r -> "High".equals(r.get("level"))).count());
        m.addAttribute("worry", rows.stream().filter(r -> !"Low".equals(r.get("level")))
                .sorted((x, y) -> (Integer) y.get("score") - (Integer) x.get("score")).limit(6).toList());
        m.addAttribute("top", rows.stream().filter(r -> r.get("avg") != null)
                .sorted((x, y) -> Double.compare((Double) y.get("avg"), (Double) x.get("avg"))).limit(5).toList());
        m.addAttribute("ready", school.list("select j.name, round(100.0 * count(*) filter (where score >= 35) / count(*))::int as pct"
                + term + " and c.grade in (10, 11) and j.name in ('Mathematics','Science','English') group by j.name order by j.name", a));
        m.addAttribute("notices", school.list("select * from notice order by created desc limit 3"));
        return "dashboard";
    }

    @PostMapping("/notices")
    String notice(@RequestParam String title, @RequestParam String body) {
        if (!school.principal()) throw School.forbidden();
        if (!title.isBlank() && !body.isBlank())
            school.run("insert into notice (title, body) values (left(:t, 120), left(:b, 1000))", "t", title, "b", body);
        return "redirect:/";
    }

    @GetMapping("/at-risk")
    String atRisk(@RequestParam(required = false) String period,
                  @RequestParam(name = "class", required = false) Integer classId, Model m) {
        var rows = school.studentRows(filters(m, period, classId), school.period(period)).stream()
                .filter(r -> !"Low".equals(r.get("level")))
                .sorted((x, y) -> (Integer) y.get("score") - (Integer) x.get("score")).toList();
        var chance = school.predictions();
        rows.forEach(r -> r.put("chance", chance.get((Integer) r.get("id"))));
        m.addAttribute("rows", rows);
        return "atrisk";
    }

    @GetMapping("/subjects")
    String subjects(@RequestParam(required = false) String period,
                    @RequestParam(name = "class", required = false) Integer classId, Model m) {
        var ids = filters(m, period, classId);
        var p = school.period(period);
        Object[] a = {"ids", ids, "y", p.year(), "t", p.term()};
        String from = " from mark m join student s on s.id = m.student_id join subject j on j.id = m.subject_id"
                + " where s.class_id in (:ids) and m.year = :y and m.term = :t";
        m.addAttribute("rows", school.list("select j.name, round(avg(score), 1) as avg, round(100.0 * count(*) filter (where score >= 35) / count(*), 1) as pass,"
                + " count(*) filter (where score >= 75) as a" + from + " group by j.name order by avg(score)", a));
        var names = school.list("select name from subject order by name").stream().map(r -> r.get("name")).toList();
        var cells = new HashMap<String, Integer>();
        school.list("select s.class_id, j.name, round(avg(score))::int as v" + from + " group by s.class_id, j.name", a)
                .forEach(r -> cells.put(r.get("class_id") + "|" + r.get("name"), (Integer) r.get("v")));
        var heat = school.classes().stream().filter(c -> ids.contains((Integer) c.get("id")))
                .map(c -> Map.of("label", c.get("label"), "values",
                        names.stream().map(n -> cells.containsKey(c.get("id") + "|" + n)
                                ? (Object) cells.get(c.get("id") + "|" + n) : "-").toList()))
                .toList();
        m.addAttribute("names", names);
        m.addAttribute("heat", heat);
        return "subjects";
    }

    @GetMapping("/watch")
    String watch(Model m) {
        m.addAttribute("rows", school.absenceWatch(school.classIds(null)));
        return "watch";
    }

    @GetMapping("/password")
    String passwordForm() {
        return "password";
    }

    @PostMapping("/password")
    String password(@RequestParam String current, @RequestParam String next, Authentication me,
                    RedirectAttributes flash) {
        var hash = (String) school.list("select password from app_user where username = :u", "u", me.getName())
                .get(0).get("password");
        if (!encoder.matches(current, hash) || next.length() < 8) {
            flash.addFlashAttribute("error", "Current password is wrong, or the new one is under 8 characters.");
            return "redirect:/password";
        }
        school.run("update app_user set password = :p where username = :u", "p", encoder.encode(next), "u", me.getName());
        flash.addFlashAttribute("ok", "Password changed.");
        return "redirect:/";
    }
}
