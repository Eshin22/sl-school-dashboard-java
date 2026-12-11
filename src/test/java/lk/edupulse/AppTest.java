package lk.edupulse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

/** Runs in a separate "itest" schema, so demo data is not touched. */
@SpringBootTest(properties = "spring.datasource.hikari.connection-init-sql=create schema if not exists itest; set search_path to itest")
@AutoConfigureMockMvc
@Transactional
class AppTest {
    @Autowired MockMvc web;
    @Autowired JdbcTemplate db;

    private static final RequestPostProcessor PRINCIPAL = user("principal").roles("PRINCIPAL");
    private static final RequestPostProcessor TEACHER = user("teacher1").roles("TEACHER");

    private int one(String sql) {
        return db.queryForObject(sql, Integer.class);
    }

    @Test
    void everyPageRenders() throws Exception {
        int id = one("select min(id) from student");
        for (var url : new String[]{"/", "/students", "/students/" + id, "/at-risk", "/subjects", "/watch", "/welfare",
                "/marks", "/marks?class=1&subject=1", "/attendance", "/upload", "/upload/template", "/export",
                "/closures", "/issues", "/password", "/teachers", "/staffing", "/students/new", "/students/" + id + "/edit"})
            web.perform(get(url).with(PRINCIPAL)).andExpect(status().isOk());
        for (var url : new String[]{"/", "/students", "/at-risk", "/subjects", "/welfare", "/attendance", "/issues", "/closures"})
            web.perform(get(url).with(TEACHER)).andExpect(status().isOk());
    }

    @Test
    void teacherIsRestricted() throws Exception {
        int other = one("select max(id) from student");
        web.perform(get("/students/" + other).with(TEACHER)).andExpect(status().isNotFound());
        web.perform(get("/teachers").with(TEACHER)).andExpect(status().isForbidden());
        web.perform(get("/students/new").with(TEACHER)).andExpect(status().isForbidden());
        web.perform(post("/closures").param("day", "2026-12-10").param("reason", "x").with(TEACHER).with(csrf()))
                .andExpect(status().isForbidden());
    }

    @Test
    void noAttendanceOnClosedDay() throws Exception {
        int room = one("select id from classroom where grade = 6 and section = 'A'");
        web.perform(post("/attendance").param("class", "" + room).param("date", "2026-12-08").with(PRINCIPAL).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertEquals(0, one("select count(*) from attendance where day = '2026-12-08'"));
    }

    @Test
    void templateImportsAndBadFileDoesNot() throws Exception {
        var template = web.perform(get("/upload/template").with(PRINCIPAL)).andReturn().getResponse().getContentAsByteArray();
        web.perform(multipart("/upload").file(new MockMultipartFile("file", template)).with(PRINCIPAL).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertEquals(65, one("select score from mark m join student s on s.id = student_id join subject j on j.id = subject_id"
                + " where admission_no = 'ADM1001' and j.name = 'Mathematics' and term = 1"));
        web.perform(multipart("/upload").file(new MockMultipartFile("file", "nonsense".getBytes())).with(PRINCIPAL).with(csrf()))
                .andExpect(status().is3xxRedirection());
    }

    @Test
    void auditLogRecordsAndCannotBeChanged() throws Exception {
        int student = one("select min(id) from student"), room = one("select class_id from student where id = " + student);
        web.perform(post("/marks").param("class", "" + room).param("subject", "1").param("year", "2026").param("term", "1")
                .param("s" + student, "99").with(PRINCIPAL).with(csrf())).andExpect(status().is3xxRedirection());
        web.perform(get("/audit").with(TEACHER)).andExpect(status().isForbidden());
        assertEquals(1, one("select count(*) from audit_log where action = 'Mark changed' and details like '%-> 99'"));
        assertEquals(1, one("select count(*) from audit_log where action = 'Change: /marks'"));
        assertEquals(1, one("select count(*) from audit_log where username = 'teacher1' and status = 403"));
        int before = one("select count(*) from audit_log");
        db.update("delete from audit_log");
        db.update("update audit_log set username = 'x'");
        assertEquals(before, one("select count(*) from audit_log where username <> 'x'"));
        web.perform(get("/audit").with(PRINCIPAL)).andExpect(status().isOk());
        web.perform(get("/audit/export").param("action", "Mark").with(PRINCIPAL)).andExpect(status().isOk());
    }

    @Test
    void riskRules() {
        assertEquals("High", School.risk(30.0, 3, 60.0, -10.0).level());
        assertEquals("Low", School.risk(70.0, 0, 96.0, 2.0).level());
    }
}
