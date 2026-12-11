create table if not exists app_user (
  id serial primary key, username varchar(40) unique not null, password varchar(100) not null,
  full_name varchar(80) not null, role varchar(10) not null);
create table if not exists classroom (
  id serial primary key, grade int not null, section varchar(2) not null,
  class_teacher_id int references app_user, unique (grade, section));
create table if not exists subject (id serial primary key, name varchar(60) unique not null);
create table if not exists teaching (
  class_id int not null references classroom, subject_id int not null references subject,
  teacher_id int not null references app_user, primary key (class_id, subject_id));
create table if not exists student (
  id serial primary key, admission_no varchar(20) unique not null, name varchar(100) not null,
  gender char(1) not null check (gender in ('M','F')), class_id int not null references classroom,
  guardian_phone varchar(20) not null default '');
create table if not exists mark (
  student_id int not null references student, subject_id int not null references subject,
  year int not null, term int not null check (term between 1 and 3),
  score int not null check (score between 0 and 100), primary key (student_id, subject_id, year, term));
create table if not exists attendance (
  student_id int not null references student, day date not null, present boolean not null,
  primary key (student_id, day));
create table if not exists intervention (
  id serial primary key, student_id int not null references student, author_id int not null references app_user,
  note varchar(1000) not null, done boolean not null default false, created timestamp not null default now());
create table if not exists notice (
  id serial primary key, title varchar(120) not null, body varchar(1000) not null,
  created timestamp not null default now());
create table if not exists barrier (
  student_id int not null references student, kind varchar(30) not null,
  support varchar(200) not null default '', primary key (student_id, kind));
create table if not exists issue (
  id serial primary key, category varchar(30) not null, description varchar(300) not null,
  urgent boolean not null default false, resolved boolean not null default false,
  reporter_id int not null references app_user, created timestamp not null default now());
create table if not exists closure (
  id serial primary key, day date unique not null, reason varchar(120) not null,
  recovered boolean not null default false);
create table if not exists audit_log (
  id bigserial primary key, at timestamptz not null default now(), username varchar(150) not null,
  action varchar(200) not null, method varchar(8) not null default '', path varchar(200) not null default '',
  status int, ip varchar(45), details varchar(1000) not null default '');
create or replace rule audit_log_no_update as on update to audit_log do instead nothing;
create or replace rule audit_log_no_delete as on delete to audit_log do instead nothing;
