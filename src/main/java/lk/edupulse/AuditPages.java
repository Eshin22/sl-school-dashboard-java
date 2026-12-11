package lk.edupulse;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.*;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

/** Principal-only view and export of the audit log. */
@Controller
public class AuditPages {
    private final School school;

    public AuditPages(School school) {
        this.school = school;
    }

    private List<Map<String, Object>> find(String user, String action, LocalDate date, int limit, int offset) {
        var sql = new StringBuilder("select to_char(at at time zone 'Asia/Colombo', 'YYYY-MM-DD HH24:MI:SS') as time,"
                + " username, action, method, path, status, ip, details from audit_log"
                + " where strpos(lower(username), lower(:u)) > 0 + case when :u = '' then -1 else 0 end"
                + " and strpos(lower(action), lower(:a)) > 0 + case when :a = '' then -1 else 0 end");
        if (date != null) sql.append(" and (at at time zone 'Asia/Colombo')::date = :d");
        sql.append(" order by id desc limit :l offset :o");
        return school.list(sql.toString(), "u", user, "a", action, "d", date, "l", limit, "o", offset);
    }

    @GetMapping("/audit")
    String page(@RequestParam(defaultValue = "") String user, @RequestParam(defaultValue = "") String action,
                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                @RequestParam(defaultValue = "1") int page, Model m) {
        page = Math.max(1, page);
        var items = find(user, action, date, 51, (page - 1) * 50);
        m.addAttribute("items", items.subList(0, Math.min(50, items.size())));
        m.addAttribute("more", items.size() > 50);
        m.addAttribute("page", page);
        m.addAttribute("user", user);
        m.addAttribute("action", action);
        m.addAttribute("date", date == null ? "" : date.toString());
        return "audit";
    }

    @GetMapping("/audit/export")
    ResponseEntity<byte[]> export(@RequestParam(defaultValue = "") String user, @RequestParam(defaultValue = "") String action,
                                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date)
            throws IOException {
        String[] keys = {"time", "username", "action", "method", "path", "status", "ip", "details"};
        var out = new ByteArrayOutputStream();
        try (var book = new XSSFWorkbook()) {
            var sheet = book.createSheet("Audit log");
            var head = sheet.createRow(0);
            for (int i = 0; i < keys.length; i++) head.createCell(i).setCellValue(keys[i]);
            int n = 1;
            for (var item : find(user, action, date, 10000, 0)) {
                var row = sheet.createRow(n++);
                for (int i = 0; i < keys.length; i++) // text cells are never evaluated as formulas
                    if (item.get(keys[i]) != null) row.createCell(i).setCellValue(item.get(keys[i]).toString());
            }
            book.write(out);
        }
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"audit_log.xlsx\"")
                .contentType(MediaType.APPLICATION_OCTET_STREAM).body(out.toByteArray());
    }
}
