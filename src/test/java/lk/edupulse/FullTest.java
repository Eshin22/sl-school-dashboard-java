package lk.edupulse;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.logout;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** Every route and action, and the audit row each leaves. Rolled back after each test. */
@SpringBootTest(properties = "spring.datasource.hikari.connection-init-sql=create schema if not exists itest; set search_path to itest")
@AutoConfigureMockMvc
@Transactional
class FullTest {
    @Autowired MockMvc web;
    @Autowired JdbcTemplate db;
    @Autowired Seeder seeder;
    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mappings;
    @Value("${DEMO_PASSWORD}") String demoPassword;

    private static final RequestPostProcessor PRINCIPAL = user("principal").roles("PRINCIPAL");
    private static final RequestPostProcessor TEACHER = user("teacher1").roles("TEACHER");

    private int one(String sql, Object... args) {
        return db.queryForObject(sql, Integer.class, args);
    }

    private int logged(String action) {
        return one("select count(*) from audit_log where action = ?", action);
    }

    private void send(MockHttpServletRequestBuilder request, RequestPostProcessor who, int expected) throws Exception {
        web.perform(request.with(who).with(csrf())).andExpect(status().is(expected));
    }

    private String page(String url, RequestPostProcessor who) throws Exception {
        return web.perform(get(url).with(who)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private int room() {
        return one("select c.id from classroom c join app_user u on u.id = class_teacher_id where username = 'teacher1'");
    }

    private int mine() {
        return one("select min(id) from student where class_id = ?", room());
    }

    private static MockMultipartFile sheet(Object[]... rows) throws Exception {
        var out = new ByteArrayOutputStream();
        try (var book = new XSSFWorkbook()) {
            var s = book.createSheet();
            for (int r = 0; r < rows.length; r++) {
                var row = s.createRow(r);
                for (int c = 0; c < rows[r].length; c++) row.createCell(c).setCellValue(String.valueOf(rows[r][c]));
            }
            book.write(out);
        }
        return new MockMultipartFile("file", out.toByteArray());
    }

    private static final Object[] HEAD = {"admission_no", "subject", "year", "term", "score"};

    @Test
    void everyRouteIsExercisedAndAudited() throws Exception {
        int id = mine();
        db.update("insert into intervention (student_id, author_id, note) select ?, id, 'x' from app_user where username = 'principal'", id);
        int note = one("select max(id) from intervention");
        db.update("insert into issue (category, description, reporter_id) select 'water', 'x', min(id) from app_user");
        int issue = one("select max(id) from issue");
        int closure = one("select min(id) from closure");

        var gets = new LinkedHashMap<String, String>();
        for (var u : new String[]{"/", "/students", "/students/new", "/at-risk", "/subjects", "/watch", "/welfare", "/marks",
                "/attendance", "/upload", "/upload/template", "/export", "/closures", "/issues", "/password", "/teachers",
                "/staffing", "/audit", "/audit/export"})
            gets.put(u, u);
        gets.put("/students/{id}", "/students/" + id);
        gets.put("/students/{id}/edit", "/students/" + id + "/edit");
        for (var url : gets.values()) {
            int before = one("select count(*) from audit_log");
            web.perform(get(url).with(PRINCIPAL)).andExpect(status().isOk());
            assertEquals(before + 1, one("select count(*) from audit_log"), url);
        }

        var posts = new LinkedHashMap<String, String>();
        posts.put("/notices", "/notices?title=t&body=b");
        posts.put("/students/new", "/students/new?admission_no=A1&name=N&gender=M&class_id=" + room() + "&guardian_phone=0771234567");
        posts.put("/students/{id}/edit", "/students/" + id + "/edit?admission_no=A2&name=N&gender=M&class_id=" + room() + "&guardian_phone=");
        posts.put("/students/{id}/notes", "/students/" + id + "/notes?note=secretwords");
        posts.put("/students/{id}/notes/{note}", "/students/" + id + "/notes/" + note);
        posts.put("/marks", "/marks?class=" + room() + "&subject=1&year=2027&term=1&s" + id + "=60");
        posts.put("/attendance", "/attendance?class=" + room() + "&date=2026-12-07");
        posts.put("/welfare", "/welfare?student=" + id + "&kind=meals&support=secretwords");
        posts.put("/issues", "/issues?category=water&description=leak&urgent=true");
        posts.put("/issues/{id}", "/issues/" + issue);
        posts.put("/closures", "/closures?day=2026-12-10&reason=rain");
        posts.put("/closures/{id}", "/closures/" + closure);
        posts.put("/teachers", "/teachers?username=newteacher&full_name=New&password=secretwords1");
        posts.put("/staffing", "/staffing?class_id=" + room() + "&subject_id=1&teacher=" + one("select id from app_user where username = 'teacher2'"));
        posts.put("/password", "/password?current=" + demoPassword + "&next=secretwords2");
        for (var url : posts.values()) {
            int before = one("select count(*) from audit_log where action like 'Change: %'");
            send(post(url), PRINCIPAL, 302);
            assertEquals(before + 1, one("select count(*) from audit_log where action like 'Change: %'"), url);
        }
        web.perform(multipart("/upload").file(sheet(HEAD)).with(PRINCIPAL).with(csrf())).andExpect(status().is3xxRedirection());
        assertEquals(1, logged("Change: /upload"));
        assertEquals(0, one("select count(*) from audit_log where details like '%secretwords%' or details like '%0771234567%'"));

        // fails when someone adds a route without testing it here
        var known = new HashSet<String>(gets.keySet());
        known.addAll(posts.keySet());
        known.addAll(List.of("/upload", "/login", "/error"));
        for (var info : mappings.getHandlerMethods().keySet())
            for (var path : info.getPatternValues()) assertTrue(known.contains(path), "untested route " + path);

        var activity = page("/audit?views=true", PRINCIPAL);
        assertTrue(activity.contains("Posted a notice"));
        page("/audit?views=true&page=2", PRINCIPAL);
    }

    @Test
    void signInOutFailureAndVisitors() throws Exception {
        web.perform(get("/")).andExpect(status().is3xxRedirection());
        assertEquals(0, one("select count(*) from audit_log"));
        web.perform(formLogin().user("principal").password("bad-guess"));
        web.perform(formLogin().user("principal").password(demoPassword));
        web.perform(logout().logoutUrl("/logout"));
        web.perform(formLogin().user("nobody").password("x"));
        assertEquals(2, logged("Failed sign in"));
        assertEquals(1, logged("Sign in"));
        assertEquals(0, one("select count(*) from audit_log where details like '%bad-guess%'"));
    }

    @Test
    void teacherIsRefusedAndThatIsLogged() throws Exception {
        for (var url : new String[]{"/teachers", "/staffing", "/audit", "/audit/export", "/students/new"})
            web.perform(get(url).with(TEACHER)).andExpect(status().isForbidden());
        assertEquals(5, one("select count(*) from audit_log where status = 403"));
        send(post("/notices?title=t&body=b"), TEACHER, 403);
        send(post("/closures?day=2026-12-10&reason=x"), TEACHER, 403);
        send(post("/closures/1"), TEACHER, 403);
        send(post("/issues/1"), TEACHER, 403);
        int other = one("select max(id) from student");
        web.perform(get("/students/" + other).with(TEACHER)).andExpect(status().isNotFound());
        send(post("/welfare?student=" + other + "&kind=money&support="), TEACHER, 403);
        int otherRoom = one("select class_id from student where id = ?", other);
        web.perform(get("/attendance?class=" + otherRoom).with(TEACHER)).andExpect(status().isForbidden());
        web.perform(get("/marks?class=" + otherRoom + "&subject=1").with(TEACHER)).andExpect(status().isForbidden());
        send(post("/attendance?class=" + otherRoom + "&date=2026-12-07"), TEACHER, 403);
        send(post("/marks?class=" + otherRoom + "&subject=1&year=2026&term=1"), TEACHER, 403);
        for (var url : new String[]{"/", "/students?q=a&page=99", "/at-risk", "/subjects", "/welfare", "/attendance", "/export"})
            page(url, TEACHER);
    }

    @Test
    void marksValidateAndLogOnlyChanges() throws Exception {
        int id = mine();
        var url = "/marks?class=" + room() + "&subject=1&year=2027&term=1&s" + id + "=";
        send(post(url + "61"), PRINCIPAL, 302);
        send(post(url + "61"), PRINCIPAL, 302);
        for (var bad : new String[]{"500", "abc", "5.5", ""}) send(post(url + bad), PRINCIPAL, 302);
        assertEquals(1, logged("Mark changed"));
        assertEquals(61, one("select score from mark where student_id = ? and year = 2027", id));
        assertTrue(page("/audit", PRINCIPAL).contains("new, 61"));
        assertTrue(page("/marks?class=" + room() + "&subject=1&year=2027&term=1", PRINCIPAL).contains("61"));
    }

    @Test
    void uploadImportsOrRejectsEverything() throws Exception {
        var adm = db.queryForObject("select admission_no from student where id = ?", String.class, mine());
        web.perform(multipart("/upload").file(sheet(HEAD, new Object[]{adm, "mathematics", 2027, 2, 55}, new Object[]{}))
                .with(PRINCIPAL).with(csrf())).andExpect(status().is3xxRedirection());
        assertEquals(1, logged("Mark changed"));
        Object[][] bad = {{"NOPE", "ICT", 2027, 1, 5}, {adm, "Alchemy", 2027, 1, 5}, {adm, "ICT", 1900, 1, 5},
                {adm, "ICT", 2027, 9, 5}, {adm, "ICT", 2027, 1, "x"}, {adm, "ICT", 2027, 1, 101}};
        for (var row : bad) {
            var flash = web.perform(multipart("/upload").file(sheet(HEAD, row)).with(PRINCIPAL).with(csrf())).andReturn().getFlashMap();
            assertTrue(String.valueOf(flash.get("error")).contains("Row 2"), Arrays.toString(row));
        }
        var flash = web.perform(multipart("/upload").file(sheet(new Object[]{"wrong"})).with(PRINCIPAL).with(csrf()))
                .andReturn().getFlashMap();
        assertNotNull(flash.get("error"));
        assertEquals(1, logged("Mark changed"));
    }

    @Test
    void formsRejectBadInput() throws Exception {
        var base = "/students/new?gender=M&class_id=" + room() + "&guardian_phone=&name=N&admission_no=";
        send(post(base), PRINCIPAL, 302);
        db.execute("savepoint dup"); // a duplicate aborts the shared test transaction
        send(post(base + "ADM1001"), PRINCIPAL, 302); // duplicate
        db.execute("rollback to savepoint dup");
        send(post("/teachers?username=a&full_name=x&password=short"), PRINCIPAL, 302);
        db.execute("savepoint dup"); // a duplicate aborts the shared test transaction
        send(post("/teachers?username=teacher1&full_name=x&password=longenough1"), PRINCIPAL, 302);
        db.execute("rollback to savepoint dup");
        send(post("/staffing?class_id=1&subject_id=1&teacher=999999"), PRINCIPAL, 403);
        send(post("/password?current=wrong&next=longenough1"), PRINCIPAL, 302);
        send(post("/attendance?class=" + room() + "&date=2999-01-01"), PRINCIPAL, 302);
        assertEquals(0, one("select count(*) from app_user where username = 'a'"));
        page("/attendance?date=2999-01-01", PRINCIPAL);
    }

    @Test
    void auditSentencesFiltersAndExport() throws Exception {
        int id = mine();
        for (var url : new String[]{"/students?class=" + room() + "&q=a", "/students/" + id, "/students/" + id + "/edit",
                "/attendance?date=2026-12-01", "/marks?class=" + room() + "&subject=1"})
            page(url, PRINCIPAL);
        var html = page("/audit?views=true&user=princ&date=" + java.time.LocalDate.now(java.time.ZoneId.of("Asia/Colombo")), PRINCIPAL);
        for (var text : new String[]{"Viewed the profile of", "Opened the edit form for", "Mathematics", "date 2026-12-01"})
            assertTrue(html.contains(text), text);
        assertFalse(page("/audit", PRINCIPAL).contains("Viewed the profile of"));
        var bytes = web.perform(get("/audit/export?views=true").with(PRINCIPAL)).andReturn().getResponse().getContentAsByteArray();
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            assertEquals("activity", book.getSheetAt(0).getRow(0).getCell(2).getStringCellValue());
            assertTrue(book.getSheetAt(0).getLastRowNum() >= 5);
        }
        assertEquals("Blocked", AuditText.result(403));
        assertEquals("Not found", AuditText.result(404));
        assertEquals("Error", AuditText.result(500));
        var none = Map.<String, String>of();
        for (var action : new String[]{"Sign in", "Sign out", "Failed sign in", "Other"})
            assertNotNull(AuditText.describe(Map.of("action", action, "details", "", "path", ""), none, none, none));
    }

    @Test
    void seederFillsAnEmptyDatabase() throws Exception {
        db.execute("truncate audit_log, closure, issue, barrier, notice, intervention, attendance, mark, student, teaching,"
                + " subject, classroom, app_user restart identity cascade");
        seeder.run(null);
        assertEquals(300, one("select count(*) from student"));
        assertEquals(15, one("select count(*) from app_user"));
    }

    @Test
    void riskLevels() {
        assertEquals("Medium", School.risk(45.0, 0, 85.0, null).level());
        assertEquals(100, School.risk(10.0, 5, 10.0, -30.0).score());
        assertEquals("Low", School.risk(null, 0, null, null).level());
    }
}
