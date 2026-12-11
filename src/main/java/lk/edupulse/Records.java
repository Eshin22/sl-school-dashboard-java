package lk.edupulse;

import java.io.*;
import java.time.LocalDate;
import java.util.*;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.*;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Students, marks, attendance and Excel. */
@Controller
public class Records {
    private static final List<String> HEADERS = List.of("admission_no", "subject", "year", "term", "score");
    private static final String SAVE_MARK = """
            insert into mark values (:s, :j, :y, :t, :v)
            on conflict (student_id, subject_id, year, term) do update set score = excluded.score""";

    private final School school;

    private final Audit audit;

    public Records(School school, Audit audit) {
        this.school = school;
        this.audit = audit;
    }

    /** Save a mark and log the old and new value if it changed. */
    private void saveMark(Object student, Object subject, int year, int term, int score) {
        Object[] key = {"s", student, "j", subject, "y", year, "t", term};
        var old = school.list("select score from mark where student_id = :s and subject_id = :j and year = :y and term = :t", key);
        Object before = old.isEmpty() ? "none" : old.get(0).get("score");
        if (before.equals(score)) return;
        school.run(SAVE_MARK, "s", student, "j", subject, "y", year, "t", term, "v", score);
        var who = school.list("select admission_no, (select name from subject where id = :j) as subject from student where id = :s", key).get(0);
        audit.change("Mark changed", "%s %s %d T%d: %s -> %d".formatted(who.get("admission_no"), who.get("subject"), year, term, before, score));
    }

    private Map<String, Object> student(int id) {
        var rows = school.list("select s.*, 'Grade ' || c.grade || '-' || c.section as class_name from student s"
                + " join classroom c on c.id = s.class_id where s.id = :id and s.class_id in (:ids)",
                "id", id, "ids", school.classIds(null));
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return rows.get(0);
    }

    @GetMapping("/students")
    String students(@RequestParam(defaultValue = "") String q,
                    @RequestParam(name = "class", required = false) Integer classId,
                    @RequestParam(defaultValue = "1") int page, Model m) {
        var needle = q.trim().toLowerCase();
        var rows = school.studentRows(school.classIds(classId), school.period(null)).stream()
                .filter(r -> (r.get("name") + " " + r.get("admission_no")).toLowerCase().contains(needle)).toList();
        int pages = Math.max(1, (rows.size() + 24) / 25);
        page = Math.max(1, Math.min(page, pages));
        m.addAttribute("rows", rows.subList((page - 1) * 25, Math.min(page * 25, rows.size())));
        m.addAttribute("found", rows.size());
        m.addAttribute("page", page);
        m.addAttribute("pages", pages);
        m.addAttribute("q", q);
        m.addAttribute("classes", school.classes());
        m.addAttribute("classId", classId);
        return "students";
    }

    @GetMapping("/students/{id}")
    String detail(@PathVariable int id, Model m) {
        var s = student(id);
        var p = school.period(null);
        var row = school.studentRows(List.of((Integer) s.get("class_id")), p).stream()
                .filter(r -> r.get("id").equals(id)).findFirst().orElseThrow();
        var periods = school.periods();
        var marks = school.list("select j.name, m.year, m.term, m.score from mark m join subject j on j.id = m.subject_id"
                + " where student_id = :id order by j.name", "id", id);
        var table = new LinkedHashMap<String, Map<String, Integer>>();
        marks.forEach(r -> table.computeIfAbsent((String) r.get("name"), k -> new HashMap<>())
                .put(new School.Period((Integer) r.get("year"), (Integer) r.get("term")).key(), (Integer) r.get("score")));
        var lines = new ArrayList<Map<String, Object>>();
        var radarLabels = new ArrayList<String>();
        var radarData = new ArrayList<Integer>();
        table.forEach((name, scores) -> {
            Integer now = scores.get(p.key());
            if (now != null) {
                radarLabels.add(name);
                radarData.add(now);
            }
            String letter = now == null ? "-" : now >= 75 ? "A" : now >= 65 ? "B" : now >= 50 ? "C" : now >= 35 ? "S" : "W";
            lines.add(Map.of("name", name, "letter", letter, "scores", periods.stream()
                    .map(x -> scores.containsKey(x.key()) ? (Object) scores.get(x.key()) : "-").toList()));
        });
        var trend = periods.stream().map(x -> table.values().stream().map(v -> v.get(x.key()))
                .filter(Objects::nonNull).mapToInt(Integer::intValue).average().orElse(0)).toList();
        m.addAttribute("charts", Map.of("radar", Map.of("labels", radarLabels, "data", radarData),
                "trend", Map.of("labels", periods.stream().map(School.Period::label).toList(), "data", trend)));
        m.addAttribute("s", s);
        m.addAttribute("row", row);
        m.addAttribute("period", p);
        m.addAttribute("headers", periods.stream().map(School.Period::label).toList());
        m.addAttribute("lines", lines);
        m.addAttribute("chance", school.predictions().get(id));
        m.addAttribute("notes", school.list("select i.*, u.username from intervention i join app_user u on u.id = author_id"
                + " where student_id = :id order by done, created desc", "id", id));
        return "student";
    }

    @PostMapping("/students/{id}/notes")
    String addNote(@PathVariable int id, @RequestParam String note) {
        student(id);
        if (!note.isBlank())
            school.run("insert into intervention (student_id, author_id, note) values (:s, :a, left(:n, 1000))",
                    "s", id, "a", school.userId(), "n", note);
        return "redirect:/students/" + id;
    }

    @PostMapping("/students/{id}/notes/{note}")
    String toggleNote(@PathVariable int id, @PathVariable int note) {
        student(id);
        school.run("update intervention set done = not done where id = :n and student_id = :s", "n", note, "s", id);
        return "redirect:/students/" + id;
    }

    @GetMapping({"/students/new", "/students/{id}/edit"})
    String form(@PathVariable(required = false) Integer id, Model m) {
        m.addAttribute("s", id != null ? student(id)
                : Map.of("admission_no", "", "name", "", "gender", "M", "class_id", 0, "guardian_phone", ""));
        m.addAttribute("action", id != null ? "/students/" + id + "/edit" : "/students/new");
        m.addAttribute("classes", school.classes());
        return "studentform";
    }

    @PostMapping({"/students/new", "/students/{id}/edit"})
    String save(@PathVariable(required = false) Integer id, @RequestParam("admission_no") String admission,
                @RequestParam String name, @RequestParam String gender, @RequestParam("class_id") int classId,
                @RequestParam("guardian_phone") String phone, RedirectAttributes flash) {
        String back = "redirect:" + (id != null ? "/students/" + id + "/edit" : "/students/new");
        if (admission.isBlank() || name.isBlank() || admission.length() > 20 || name.length() > 100 || phone.length() > 20) {
            flash.addFlashAttribute("error", "Check the admission number, name and phone.");
            return back;
        }
        Object[] a = {"a", admission.trim(), "n", name.trim(), "g", gender, "c", classId, "p", phone.trim(), "id", id};
        try {
            if (id == null)
                school.run("insert into student (admission_no, name, gender, class_id, guardian_phone) values (:a, :n, :g, :c, :p)", a);
            else
                school.run("update student set admission_no = :a, name = :n, gender = :g, class_id = :c, guardian_phone = :p where id = :id", a);
        } catch (DuplicateKeyException e) {
            flash.addFlashAttribute("error", "That admission number is already used.");
            return back;
        }
        flash.addFlashAttribute("ok", "Student saved.");
        return "redirect:/students";
    }

    @GetMapping("/marks")
    String marks(@RequestParam(name = "class", required = false) Integer classId,
                 @RequestParam(required = false) Integer subject, @RequestParam(required = false) Integer year,
                 @RequestParam(required = false) Integer term, Model m) {
        var latest = school.period(null);
        int y = year == null ? latest.year() : year, t = term == null ? latest.term() : term;
        if (classId != null && subject != null) {
            if (!school.classIds(null).contains(classId) || !school.canEditMarks(classId, subject)) throw School.forbidden();
            m.addAttribute("rows", school.list("select s.id, s.admission_no, s.name, m.score from student s left join mark m"
                    + " on m.student_id = s.id and m.subject_id = :j and m.year = :y and m.term = :t"
                    + " where s.class_id = :c order by s.name", "j", subject, "y", y, "t", t, "c", classId));
        }
        m.addAttribute("classes", school.classes());
        m.addAttribute("subjects", school.list("select * from subject order by name"));
        m.addAttribute("classId", classId);
        m.addAttribute("subject", subject);
        m.addAttribute("year", y);
        m.addAttribute("term", t);
        return "marks";
    }

    @Transactional
    @PostMapping("/marks")
    public String saveMarks(@RequestParam("class") int classId, @RequestParam int subject, @RequestParam int year,
                            @RequestParam int term, @RequestParam Map<String, String> all, RedirectAttributes flash) {
        if (!school.classIds(null).contains(classId) || !school.canEditMarks(classId, subject)
                || term < 1 || term > 3 || year < 2000 || year > 2100) throw School.forbidden();
        int saved = 0, skipped = 0;
        for (var s : school.list("select id from student where class_id = :c", "c", classId)) {
            var raw = all.getOrDefault("s" + s.get("id"), "").trim();
            if (raw.isEmpty()) continue;
            Integer score = whole(raw);
            if (score == null || score < 0 || score > 100) {
                skipped++;
                continue;
            }
            saveMark(s.get("id"), subject, year, term, score);
            saved++;
        }
        flash.addFlashAttribute("ok", saved + " marks saved" + (skipped > 0 ? ", " + skipped + " invalid skipped." : "."));
        return "redirect:/marks?class=" + classId + "&subject=" + subject + "&year=" + year + "&term=" + term;
    }

    private static Integer whole(String raw) {
        try {
            double d = Double.parseDouble(raw.trim());
            return d == Math.rint(d) ? (int) d : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private List<Map<String, Object>> attendanceClasses() {
        return school.classes().stream()
                .filter(c -> school.principal() || Objects.equals(c.get("class_teacher_id"), school.userId())).toList();
    }

    @GetMapping("/attendance")
    String attendance(@RequestParam(name = "class", required = false) Integer classId,
                      @RequestParam(required = false) LocalDate date, Model m) {
        var allowed = attendanceClasses();
        if (classId == null && !allowed.isEmpty()) classId = (Integer) allowed.get(0).get("id");
        var chosen = classId;
        if (chosen != null && allowed.stream().noneMatch(c -> c.get("id").equals(chosen))) throw School.forbidden();
        if (date == null || date.isAfter(LocalDate.now())) date = LocalDate.now();
        if (chosen != null)
            m.addAttribute("rows", school.list("select s.id, s.admission_no, s.name, coalesce(a.present, true) as present"
                    + " from student s left join attendance a on a.student_id = s.id and a.day = :d"
                    + " where s.class_id = :c order by s.name", "d", date, "c", chosen));
        m.addAttribute("classes", allowed);
        m.addAttribute("classId", chosen);
        m.addAttribute("date", date.toString());
        return "attendance";
    }

    @Transactional
    @PostMapping("/attendance")
    public String saveAttendance(@RequestParam("class") int classId, @RequestParam LocalDate date,
                                 @RequestParam(required = false) List<Integer> present, RedirectAttributes flash) {
        if (attendanceClasses().stream().noneMatch(c -> c.get("id").equals(classId))) throw School.forbidden();
        String back = "redirect:/attendance?class=" + classId + "&date=" + date;
        if (date.isAfter(LocalDate.now()) || school.count("select count(*) from closure where day = :d", "d", date) > 0) {
            flash.addFlashAttribute("error", "Not saved: that day is in the future or the school was closed.");
            return back;
        }
        var here = present == null || present.isEmpty() ? List.of(-1) : present;
        school.run("""
                insert into attendance select id, :d, id in (:here) from student where class_id = :c
                on conflict (student_id, day) do update set present = excluded.present""",
                "d", date, "here", here, "c", classId);
        flash.addFlashAttribute("ok", "Attendance saved.");
        return back;
    }

    private static ResponseEntity<byte[]> download(Workbook book, String name) throws IOException {
        var out = new ByteArrayOutputStream();
        book.write(out);
        book.close();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(out.toByteArray());
    }

    private static void write(Sheet sheet, int at, Object... values) {
        var row = sheet.createRow(at);
        for (int i = 0; i < values.length; i++) {
            if (values[i] instanceof Number n) row.createCell(i).setCellValue(n.doubleValue());
            else if (values[i] != null) row.createCell(i).setCellValue(values[i].toString()); // stored as text, never a formula
        }
    }

    @GetMapping("/export")
    ResponseEntity<byte[]> export() throws IOException {
        var book = new XSSFWorkbook();
        var sheet = book.createSheet("Students");
        write(sheet, 0, "Admission no", "Name", "Class", "Average", "Attendance %", "Risk", "Reasons");
        int at = 1;
        for (var r : school.studentRows(school.classIds(null), school.period(null)))
            write(sheet, at++, r.get("admission_no"), r.get("name"), r.get("class_name"), r.get("avg"),
                    r.get("attendance"), r.get("level"), r.get("reasons"));
        return download(book, "students.xlsx");
    }

    @GetMapping("/upload/template")
    ResponseEntity<byte[]> template() throws IOException {
        var book = new XSSFWorkbook();
        var sheet = book.createSheet("Marks");
        write(sheet, 0, HEADERS.toArray());
        var first = school.list("select admission_no from student where class_id in (:ids) order by admission_no limit 1",
                "ids", school.classIds(null));
        if (!first.isEmpty())
            write(sheet, 1, first.get(0).get("admission_no"), "Mathematics", LocalDate.now().getYear(), 1, 65);
        return download(book, "marks_template.xlsx");
    }

    @GetMapping("/upload")
    String uploadForm() {
        return "upload";
    }

    @Transactional
    @PostMapping("/upload")
    public String upload(@RequestParam MultipartFile file, RedirectAttributes flash) {
        var errors = new ArrayList<String>();
        var items = new ArrayList<Object[]>();
        var format = new DataFormatter();
        try (var book = new XSSFWorkbook(file.getInputStream())) {
            var sheet = book.getSheetAt(0);
            var head = sheet.getRow(0);
            for (int i = 0; i < HEADERS.size(); i++)
                if (head == null || !format.formatCellValue(head.getCell(i)).trim().equalsIgnoreCase(HEADERS.get(i)))
                    throw new IllegalArgumentException();
            for (int n = 1; n <= sheet.getLastRowNum() && errors.size() < 10; n++) {
                var row = sheet.getRow(n);
                if (row == null) continue;
                var c = new String[5];
                for (int i = 0; i < 5; i++) c[i] = format.formatCellValue(row.getCell(i)).trim();
                if (String.join("", c).isEmpty()) continue;
                var st = school.list("select id, class_id from student where admission_no = :a and class_id in (:ids)",
                        "a", c[0], "ids", school.classIds(null));
                var su = school.list("select id from subject where lower(name) = lower(:n)", "n", c[1]);
                Integer y = whole(c[2]), t = whole(c[3]), v = whole(c[4]);
                String problem = st.isEmpty() ? "unknown admission number, or not your student"
                        : su.isEmpty() ? "unknown subject"
                        : !school.canEditMarks((Integer) st.get(0).get("class_id"), (Integer) su.get(0).get("id")) ? "you do not teach this subject to this class"
                        : y == null || y < 2000 || y > 2100 || t == null || t < 1 || t > 3 ? "invalid year or term"
                        : v == null || v < 0 || v > 100 ? "score must be 0-100" : null;
                if (problem != null) errors.add("Row " + (n + 1) + ": " + problem);
                else items.add(new Object[]{st.get(0).get("id"), su.get(0).get("id"), y, t, v});
            }
        } catch (Exception e) {
            errors.add("Not a readable .xlsx file with the template's first row.");
        }
        if (errors.isEmpty()) {
            items.forEach(i -> saveMark(i[0], i[1], (Integer) i[2], (Integer) i[3], (Integer) i[4]));
            flash.addFlashAttribute("ok", "Imported " + items.size() + " marks.");
        } else {
            flash.addFlashAttribute("error", String.join("; ", errors));
        }
        return "redirect:/upload";
    }
}
