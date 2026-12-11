package lk.edupulse;

import java.time.LocalDate;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Welfare, facility issues, closures, teachers and staffing. */
@Controller
public class Operations {
    private static final Map<String, String> NEEDS = ordered("money", "Financial difficulty", "meals", "Missing meals",
            "transport", "Transport", "health", "Health", "special", "Special learning needs", "family", "Family situation");
    private static final Map<String, String> TYPES = ordered("water", "Water", "toilet", "Sanitation",
            "safety", "Building safety", "weather", "Flood or storm damage", "equipment", "Furniture or equipment");

    private final School school;
    private final PasswordEncoder encoder;

    public Operations(School school, PasswordEncoder encoder) {
        this.school = school;
        this.encoder = encoder;
    }

    private static Map<String, String> ordered(String... pairs) {
        var map = new LinkedHashMap<String, String>();
        for (int i = 0; i < pairs.length; i += 2) map.put(pairs[i], pairs[i + 1]);
        return map;
    }

    /** Students whose sensitive details this user may handle: own class only, unless principal. */
    private List<Map<String, Object>> welfareStudents() {
        return school.list("select s.id, s.name, s.admission_no from student s join classroom c on c.id = s.class_id"
                + " where :all or c.class_teacher_id = :me order by s.name", "all", school.principal(), "me", school.userId());
    }

    @GetMapping("/welfare")
    String welfare(Model m) {
        var students = welfareStudents();
        var ids = students.isEmpty() ? List.of(-1) : students.stream().map(s -> s.get("id")).toList();
        var items = school.list("select b.*, s.name, 'Grade ' || c.grade || '-' || c.section as class_name from barrier b"
                + " join student s on s.id = b.student_id join classroom c on c.id = s.class_id"
                + " where b.student_id in (:ids) order by s.name", "ids", ids);
        var summary = new LinkedHashMap<String, Long>();
        NEEDS.forEach((k, label) -> summary.put(label, items.stream().filter(i -> k.equals(i.get("kind"))).count()));
        items.forEach(i -> i.put("label", NEEDS.get((String) i.get("kind"))));
        m.addAttribute("items", items);
        m.addAttribute("summary", summary);
        m.addAttribute("students", students);
        m.addAttribute("needs", NEEDS);
        return "welfare";
    }

    @PostMapping("/welfare")
    String addNeed(@RequestParam int student, @RequestParam String kind, @RequestParam String support,
                   RedirectAttributes flash) {
        if (!NEEDS.containsKey(kind) || welfareStudents().stream().noneMatch(s -> s.get("id").equals(student)))
            throw School.forbidden();
        school.run("insert into barrier values (:s, :k, left(:p, 200)) on conflict (student_id, kind)"
                + " do update set support = excluded.support", "s", student, "k", kind, "p", support);
        flash.addFlashAttribute("ok", "Support need recorded.");
        return "redirect:/welfare";
    }

    @GetMapping("/issues")
    String issues(Model m) {
        var items = school.list("select i.*, u.username from issue i join app_user u on u.id = reporter_id"
                + " order by resolved, urgent desc, created desc");
        items.forEach(i -> i.put("label", TYPES.get((String) i.get("category"))));
        m.addAttribute("items", items);
        m.addAttribute("types", TYPES);
        return "issues";
    }

    @PostMapping("/issues")
    String report(@RequestParam String category, @RequestParam String description,
                  @RequestParam(defaultValue = "false") boolean urgent) {
        if (TYPES.containsKey(category) && !description.isBlank())
            school.run("insert into issue (category, description, urgent, reporter_id) values (:c, left(:d, 300), :u, :r)",
                    "c", category, "d", description, "u", urgent, "r", school.userId());
        return "redirect:/issues";
    }

    @PostMapping("/issues/{id}")
    String resolve(@PathVariable int id) {
        if (!school.principal()) throw School.forbidden();
        school.run("update issue set resolved = not resolved where id = :id", "id", id);
        return "redirect:/issues";
    }

    @GetMapping("/closures")
    String closures(Model m) {
        m.addAttribute("items", school.list("select * from closure order by day desc"));
        m.addAttribute("owed", school.count("select count(*) from closure where not recovered"));
        return "closures";
    }

    @PostMapping("/closures")
    String addClosure(@RequestParam LocalDate day, @RequestParam String reason) {
        if (!school.principal()) throw School.forbidden();
        if (!reason.isBlank())
            school.run("insert into closure (day, reason) values (:d, left(:r, 120)) on conflict (day) do nothing",
                    "d", day, "r", reason);
        return "redirect:/closures";
    }

    @PostMapping("/closures/{id}")
    String recovered(@PathVariable int id) {
        if (!school.principal()) throw School.forbidden();
        school.run("update closure set recovered = not recovered where id = :id", "id", id);
        return "redirect:/closures";
    }

    @GetMapping("/teachers")
    String teachers(Model m) {
        var p = school.period(null);
        m.addAttribute("rows", school.list("""
                select u.full_name, u.username,
                       string_agg(distinct j.name, ', ') as subjects, count(distinct (t.class_id, t.subject_id)) as load,
                       round(avg(m.score), 1) as avg
                from app_user u left join teaching t on t.teacher_id = u.id left join subject j on j.id = t.subject_id
                  left join student s on s.class_id = t.class_id
                  left join mark m on m.student_id = s.id and m.subject_id = t.subject_id and m.year = :y and m.term = :t
                where u.role = 'TEACHER' group by u.id order by u.id""", "y", p.year(), "t", p.term()));
        return "teachers";
    }

    @PostMapping("/teachers")
    String addTeacher(@RequestParam String username, @RequestParam("full_name") String name,
                      @RequestParam String password, RedirectAttributes flash) {
        if (!username.matches("[A-Za-z0-9_.]{3,40}") || name.isBlank() || password.length() < 8) {
            flash.addFlashAttribute("error", "Username needs 3-40 letters or digits; password at least 8 characters.");
            return "redirect:/teachers";
        }
        try {
            school.run("insert into app_user (username, password, full_name, role) values (:u, :p, left(:n, 80), 'TEACHER')",
                    "u", username, "p", encoder.encode(password), "n", name);
            flash.addFlashAttribute("ok", "Teacher added.");
        } catch (DuplicateKeyException e) {
            flash.addFlashAttribute("error", "That username is taken.");
        }
        return "redirect:/teachers";
    }

    @GetMapping("/staffing")
    String staffing(Model m) {
        m.addAttribute("gaps", school.list("""
                select c.id as class_id, j.id as subject_id, 'Grade ' || c.grade || '-' || c.section || ' · ' || j.name as label
                from classroom c cross join subject j
                where not exists (select 1 from teaching t where t.class_id = c.id and t.subject_id = j.id)
                order by c.grade, c.section, j.name"""));
        m.addAttribute("teachers", school.list("select u.id, u.username, count(t.*) as load from app_user u"
                + " left join teaching t on t.teacher_id = u.id where u.role = 'TEACHER' group by u.id order by load, u.id"));
        return "staffing";
    }

    @PostMapping("/staffing")
    String assign(@RequestParam("class_id") int classId, @RequestParam("subject_id") int subjectId,
                  @RequestParam int teacher, RedirectAttributes flash) {
        if (school.count("select count(*) from app_user where id = :id and role = 'TEACHER'", "id", teacher) == 0)
            throw School.forbidden();
        school.run("insert into teaching values (:c, :s, :t) on conflict (class_id, subject_id) do update set teacher_id = excluded.teacher_id",
                "c", classId, "s", subjectId, "t", teacher);
        flash.addFlashAttribute("ok", "Teacher assigned.");
        return "redirect:/staffing";
    }
}
