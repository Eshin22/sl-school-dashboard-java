package lk.edupulse;

import java.util.*;
import java.util.regex.Pattern;

/** Turns raw audit rows into plain sentences. */
final class AuditText {
    private static final Map<String, String> PAGES = Map.ofEntries(Map.entry("", "the dashboard"),
            Map.entry("students", "the student list"), Map.entry("at-risk", "the at-risk list"),
            Map.entry("watch", "dropout watch"), Map.entry("welfare", "student welfare"),
            Map.entry("subjects", "subject analysis"), Map.entry("teachers", "the teachers page"),
            Map.entry("staffing", "staffing gaps"), Map.entry("marks", "mark entry"),
            Map.entry("attendance", "attendance"), Map.entry("closures", "school closures"),
            Map.entry("issues", "facility issues"), Map.entry("upload", "Excel upload"),
            Map.entry("upload/template", "the marks template"), Map.entry("export", "the student list (Excel)"),
            Map.entry("audit", "the audit log"), Map.entry("audit/export", "the audit log (Excel)"),
            Map.entry("password", "the password page"), Map.entry("students/new", "the new student form"));
    private static final Map<String, String> CHANGES = Map.of("notices", "Posted a notice",
            "attendance", "Saved attendance", "marks", "Submitted the mark sheet", "upload", "Uploaded a marks file",
            "welfare", "Recorded a student support need", "staffing", "Assigned a teacher to a subject",
            "password", "Changed their password", "students/new", "Added a student", "teachers", "Added a teacher");
    private static final Pattern STUDENT = Pattern.compile("students/(\\d+)(/.*)?");

    private AuditText() {}

    static String describe(Map<String, Object> row, Map<String, String> classes, Map<String, String> students,
                           Map<String, String> subjects) {
        var action = (String) row.get("action");
        var details = (String) row.get("details");
        boolean change = action.startsWith("Change: ");
        if (!change && !action.startsWith("View: ")) {
            return switch (action) {
                case "Mark changed" -> "Changed a mark: " + details.replace(": none ->", ": new,").replace(" -> ", " to ");
                case "Sign in" -> "Signed in";
                case "Sign out" -> "Signed out";
                case "Failed sign in" -> "Tried to sign in with a wrong password";
                default -> action;
            };
        }
        var path = ((String) row.get("path")).replaceAll("^/+|/+$", "");
        var student = STUDENT.matcher(path);
        if (student.matches()) {
            var who = students.getOrDefault(student.group(1), "a student");
            var rest = student.group(2);
            if (rest != null && rest.startsWith("/edit")) return (change ? "Edited the details of " : "Opened the edit form for ") + who;
            return (change ? "Updated follow-up notes for " : "Viewed the profile of ") + who;
        }
        var first = path.split("/")[0];
        String text;
        if (!change) text = "Opened " + PAGES.getOrDefault(path, path);
        else if (first.equals("issues")) text = "Reported or updated a facility issue";
        else if (first.equals("closures")) text = "Added or updated a school closure";
        else text = CHANGES.getOrDefault(path, "Updated " + PAGES.getOrDefault(first, path));
        var values = new HashMap<String, String>();
        for (var part : details.split("; ")) {
            var kv = part.split("=", 2);
            if (kv.length == 2) values.put(kv[0], kv[1]);
        }
        var extra = new ArrayList<String>();
        if (classes.containsKey(values.get("class"))) extra.add(classes.get(values.get("class")));
        if (subjects.containsKey(values.get("subject"))) extra.add(subjects.get(values.get("subject")));
        if (!values.getOrDefault("date", "").isEmpty()) extra.add("date " + values.get("date"));
        if (!values.getOrDefault("q", "").isEmpty()) extra.add("search \"" + values.get("q") + "\"");
        return extra.isEmpty() ? text : text + " (" + String.join(", ", extra) + ")";
    }

    static String result(Object status) {
        if (status == null || (Integer) status < 400) return "OK";
        return (Integer) status == 403 ? "Blocked" : (Integer) status == 404 ? "Not found" : "Error";
    }
}
