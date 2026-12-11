package lk.edupulse;

import java.sql.Date;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Fills an empty database with synthetic demo data. */
@Component
public class Seeder implements ApplicationRunner {
    private final JdbcTemplate db;
    private final PasswordEncoder encoder;
    private final String demoPassword;

    public Seeder(JdbcTemplate db, PasswordEncoder encoder, @Value("${DEMO_PASSWORD}") String demoPassword) {
        this.db = db;
        this.encoder = encoder;
        this.demoPassword = demoPassword;
    }

    private int insert(String sql, Object... args) {
        return db.queryForObject(sql + " returning id", Integer.class, args);
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (db.queryForObject("select count(*) from app_user", Integer.class) > 0) return;
        var rnd = new Random(7);
        var hash = encoder.encode(demoPassword);
        String user = "insert into app_user (username, password, full_name, role) values (?, ?, ?, ?)";
        int principal = insert(user, "principal", hash, "Demo Principal", "PRINCIPAL");
        var teachers = new ArrayList<Integer>();
        for (int i = 1; i <= 14; i++) teachers.add(insert(user, "teacher" + i, hash, "Teacher " + i, "TEACHER"));

        String[] names = {"Mathematics", "Science", "English", "Sinhala", "History", "Religion", "ICT"};
        int[] hardness = {-8, -4, -6, 5, 2, 8, 3};
        var subjects = new ArrayList<Integer>();
        for (var n : names) subjects.add(insert("insert into subject (name) values (?)", n));

        var days = new ArrayList<LocalDate>();
        for (var d = LocalDate.of(2026, 1, 5); !d.isAfter(LocalDate.of(2026, 12, 4)); d = d.plusDays(1))
            if (d.getDayOfWeek() != DayOfWeek.SATURDAY && d.getDayOfWeek() != DayOfWeek.SUNDAY
                    && d.getMonthValue() != 4 && d.getMonthValue() != 8) days.add(d);

        String[] male = {"Kasun", "Nimal", "Tharindu", "Sahan", "Dinuka", "Ravindu", "Arun", "Kavin", "Fazil", "Pradeep"};
        String[] female = {"Nethmi", "Sanduni", "Dilini", "Hiruni", "Kavya", "Priya", "Fathima", "Ishara", "Amaya", "Tharushi"};
        String[] last = {"Perera", "Fernando", "Silva", "Jayasinghe", "Bandara", "Wickramasinghe", "Rajapaksha",
                "Selvarajah", "Nazeer", "Gunawardena", "Kumarasinghe", "Sivakumar"};
        var marks = new ArrayList<Object[]>();
        var attendance = new ArrayList<Object[]>();
        var students = new ArrayList<Integer>();
        int number = 1000, room = 0;
        for (int grade = 6; grade <= 11; grade++) {
            for (String section : new String[]{"A", "B"}) {
                int c = insert("insert into classroom (grade, section, class_teacher_id) values (?, ?, ?)",
                        grade, section, teachers.get(room));
                for (int j = 0; j < names.length; j++) // a few left unassigned to show staffing gaps
                    if ((room * names.length + j) % 23 != 5)
                        db.update("insert into teaching values (?, ?, ?)", c, subjects.get(j), teachers.get(j * 2 + room % 2));
                room++;
                for (int i = 0; i < 25; i++) {
                    boolean boy = rnd.nextBoolean();
                    var pool = boy ? male : female;
                    int s = insert("insert into student (admission_no, name, gender, class_id) values (?, ?, ?, ?)",
                            "ADM" + (++number), pool[rnd.nextInt(pool.length)] + " " + last[rnd.nextInt(last.length)],
                            boy ? "M" : "F", c);
                    students.add(s);
                    double ability = 57 + 14 * rnd.nextGaussian(), drift = 5 * rnd.nextGaussian();
                    double rate = Math.min(.99, Math.max(.55, .91 + .07 * rnd.nextGaussian() + (ability - 57) / 600));
                    for (int term = 1; term <= 3; term++)
                        for (int j = 0; j < names.length; j++) {
                            long score = Math.round(ability + hardness[j] + drift * (term - 1) + 7 * rnd.nextGaussian());
                            marks.add(new Object[]{s, subjects.get(j), 2026, term, (int) Math.max(0, Math.min(100, score))});
                        }
                    boolean absentLately = students.size() % 47 == 4;
                    for (int d = 0; d < days.size(); d++)
                        attendance.add(new Object[]{s, Date.valueOf(days.get(d)),
                                !(absentLately && d >= days.size() - 5) && rnd.nextDouble() < rate});
                }
            }
        }
        db.batchUpdate("insert into mark values (?, ?, ?, ?, ?)", marks);
        db.batchUpdate("insert into attendance values (?, ?, ?)", attendance);

        db.update("insert into notice (title, body) values ('Welcome', 'This system holds synthetic demo data only.')");
        String[] kinds = {"money", "meals", "transport", "health", "special", "family"};
        String[] support = {"Free books arranged", "Mid-day meal", "", "Referred to clinic", "Extra class", ""};
        for (int i = 0; i < 24; i++)
            db.update("insert into barrier values (?, ?, ?)", students.get(i * 11), kinds[i % 6], support[(i / 2) % 6]);
        Object[][] issues = {{"water", "Drinking water tank leaking near Grade 6 block", true, false},
                {"toilet", "Two girls' toilets out of order", true, false},
                {"safety", "Cracked wall in the old hall", false, false},
                {"weather", "Roof sheets lifted in Grade 9 classroom", true, true},
                {"equipment", "12 desks and chairs need repair", false, false}};
        for (var i : issues)
            db.update("insert into issue (category, description, urgent, resolved, reporter_id) values (?, ?, ?, ?, ?)",
                    i[0], i[1], i[2], i[3], principal);
        db.update("insert into closure (day, reason, recovered) values ('2026-08-04', 'Flooding', true),"
                + " ('2026-12-08', 'Heavy rain', false), ('2026-12-09', 'Heavy rain', false)");
        for (int i = 3; i < students.size(); i += 47)
            db.update("insert into intervention (student_id, author_id, note) values (?, ?, 'Phoned guardian about repeated absence.')",
                    students.get(i), principal);
    }
}
