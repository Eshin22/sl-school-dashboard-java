# EduPulse (Java)

Spring Boot 3, Thymeleaf, Spring Security and PostgreSQL. Java version of the Django dashboard.

![Principal dashboard with summary cards and charts](docs/dashboard.png)

*Preview with synthetic demo data.*

## Run
Needs Java 21 and Maven. Copy `.env.example` to `.env`, fill it in, create the database, then
run `run.bat` (or `mvn spring-boot:run`) and open http://127.0.0.1:8080

Tables and synthetic demo data are created on first start.
Users: `principal`, `teacher1` to `teacher14`; password is `DEMO_PASSWORD` in `.env`.

## Audit log
Every request, sign-in and mark change is stored in the append-only `audit_log` table. The principal can filter and export it under **Audit log**.

## Test
    mvn test

## Before real use
Demo data only. Change passwords, use a dedicated database user, HTTPS and backups.
