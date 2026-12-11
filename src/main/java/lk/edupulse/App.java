package lk.edupulse;

import java.util.List;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;

@SpringBootApplication
public class App {
    public static void main(String[] args) {
        SpringApplication.run(App.class, args);
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    UserDetailsService users(JdbcTemplate db) {
        return name -> {
            List<User> found = db.query("select username, password, role from app_user where username = ?",
                    (rs, i) -> (User) User.withUsername(rs.getString(1)).password(rs.getString(2))
                            .roles(rs.getString(3)).build(), name);
            if (found.isEmpty()) throw new UsernameNotFoundException(name);
            return found.get(0);
        };
    }

    @Bean
    SecurityFilterChain security(HttpSecurity http, Audit audit) throws Exception {
        return http
                .authorizeHttpRequests(a -> a
                        .requestMatchers("/app.css", "/login").permitAll()
                        .requestMatchers("/teachers/**", "/audit/**", "/staffing/**", "/students/new", "/students/*/edit")
                        .hasRole("PRINCIPAL")
                        .anyRequest().authenticated())
                .formLogin(f -> f.loginPage("/login").defaultSuccessUrl("/", true).permitAll())
                .logout(Customizer.withDefaults())
                .addFilterBefore(new AuditFilter(audit), AuthorizationFilter.class)
                .build();
    }
}
