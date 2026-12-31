# CollegeElectiveSystem · College Elective Course Management System

> A college elective course management system built with **Spring Boot 3 + Vue 3 + Redis**.
> It supports student wish submission & lottery-based enrolment, teacher course & grade management,
> and administrative academic affairs management, with automatic class-time conflict detection.
>
> **Enrolment is "wish + unified draw"**: students submit ranked wishes with a point budget,
> seats are allocated once after the deadline, and R1 results can be dropped before R2 locks.

[![Java](https://img.shields.io/badge/Java-21-orange)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.3.5-brightgreen)](https://spring.io/projects/spring-boot)
[![Vue](https://img.shields.io/badge/Vue-3.5-42b883)](https://vuejs.org/)
[![Redis](https://img.shields.io/badge/Redis-7.x-dc382d)](https://redis.io/)
[![MySQL](https://img.shields.io/badge/MySQL-8.0-4479a1)](https://www.mysql.com/)
[![License](https://img.shields.io/badge/License-MITNC--1.1-blue)](./LICENSE)

[中文文档](./README.md)

---

## Table of Contents

- [Introduction](#introduction)
- [Screenshots](#screenshots)
- [Current Status](#current-status)
- [Core Features](#core-features)
- [Tech Stack](#tech-stack)
- [Architecture](#architecture)
- [Quick Start](#quick-start)
- [Project Structure](#project-structure)
- [Student Mini Program](#student-mini-program)
- [Database Design](#database-design)
- [API Documentation](#api-documentation)
- [Concurrency Strategy](#concurrency-strategy)
- [Demo Accounts](#demo-accounts)
- [FAQ](#faq)
- [Contributing](#contributing)

---

## Introduction

The system serves three roles — **Student / Teacher / Admin** — covering course enrolment,
scheduling, grading, course evaluation, notices and academic statistics.
Seats are allocated by a single draw after the wish window closes, which keeps the result
independent of network speed; class-time conflicts are detected automatically.

| Role | Capabilities |
| --- | --- |
| **STUDENT** | Submit wishes and view draw results, view / drop own selections, view personal timetable, view grades & GPA, submit course evaluations, read notices |
| **TEACHER** | View teaching courses, view student rosters, input / publish / revoke / correct grades, view teaching timetable, view evaluations of own courses, read notices |
| **ADMIN** | Course & schedule management, student/teacher management, departments/majors/classrooms, semesters & wish windows, notices, operation logs, enrollment switch & count recount, lottery phase console & batch report, evaluation moderation & statistics |

---

## Screenshots

### Demos

**Student · Wish submission** — browse courses, reorder wishes and allocate points, with a live summary on the right:

![Wish submission](./docs/images/00-wishes-flow.gif)

**Admin · Lottery report** — open a round's batch from the console to inspect its seed, per-course seats and per-wish outcome:

![Lottery report](./docs/images/00-lottery-report.gif)

**Student · Timetable** — weekly schedule rendering; click a course card to view details:

![Timetable](./docs/images/00-timetable-detail.gif)

**Admin · Dashboard** — statistics, charts and the enrolment switch:

![Admin Dashboard](./docs/images/00-admin-dashboard.gif)

### Student

**Wish submission** — submit wishes (priority + points) during the window; courses that violate hard
constraints (time conflict, credit cap) are greyed out with a reason, soft conflicts only warn.
The right-hand panel keeps a live summary of points and wish count:

![Student wish submission](./docs/images/02-student-wishes.png)

**Lottery result** — hit count, the reproducible random seed, per-wish ranking and miss reasons.
Results stay reviewable by semester and round (including after the round is closed);
R1 results can be dropped, R2 results are final:

![Student lottery result](./docs/images/03-student-result.png)

<details>
<summary>More student screenshots (selections, timetable, grades, evaluations)</summary>

**My selections** — filter by semester / status, credit total of the current filter and the drop action:

![My selections](./docs/images/04-student-selections.png)

**My timetable** — 9 periods × 7 days grid with weeks, period times and classroom:

![Student timetable](./docs/images/05-student-timetable.png)

**My grades** — total credits / earned credits / average score / GPA plus the grade list:

![Student grades](./docs/images/06-student-grades.png)

**Course evaluation** — pending and submitted tabs, four-dimension star ratings, quick tags and anonymous submission:

![Student evaluations](./docs/images/07-student-reviews.png)

</details>

### Teacher

**My courses** — courses of the selected semester with enrolment progress, plus direct entries to the roster and grade input:

![Teacher courses](./docs/images/08-teacher-workbench.png)

**Teaching timetable** — all of the teacher's courses laid out by period, so conflicts are obvious:

![Teaching timetable](./docs/images/09-teacher-timetable.png)

**Grade input** — the total score is `usual × 30% + exam × 70%`; batch fill, pagination, status filters with
published / draft counters, save as draft, publish or revoke for the whole class, and **per-student correction**
(reason required, before/after values fully logged, other students untouched); plus an export → edit in Excel →
import round trip (import only refills the page; saving is a separate step):

![Grade input](./docs/images/10-teacher-grades.png)

<details>
<summary>More teacher screenshots (evaluations)</summary>

**Course evaluation** — average score, four dimension scores and the number of respondents per course:

![Teacher evaluations](./docs/images/11-teacher-reviews.png)

</details>

### Admin

**Dashboard** — student / teacher / course / enrolment / department statistics, department and grade
distribution charts, top-10 hot courses, plus the enrolment switch and wish-window shortcuts:

![Admin Dashboard](./docs/images/12-admin-dashboard.png)

**Lottery management** — phase console (R1 wish → draw → publish → R2 → close), batch list and the batch seed / seat report:

![Lottery management](./docs/images/14-admin-lottery.png)

**Semester & enrolment settings** — term dates, wish window, evaluation window and "set as current":

![Semester management](./docs/images/13-admin-semesters.png)

<details>
<summary>More admin screenshots (courses, students, teachers, evaluations, notices, base info, logs, login locks)</summary>

**Course management** — CRUD, scheduling, batch import/export and "recount enrolled students":

![Course management](./docs/images/15-admin-courses.png)

**Student management** — profiles, batch import / enable / disable / reset password, plus admin-assisted enrolment and drop:

![Student management](./docs/images/16-admin-students.png)

**Teacher management** — teacher profiles, batch import, password reset and account status:

![Teacher management](./docs/images/17-admin-teachers.png)

**Evaluation management** — totals / public / hidden / average score / response-rate stats with publish, hide, delete and batch actions:

![Evaluation management](./docs/images/18-admin-reviews.png)

**Notice management** — pin to top, target role (student / teacher), publish / take down and batch actions:

![Notice management](./docs/images/19-admin-notices.png)

**Base info** — department, major and classroom dictionaries with batch import:

![Base info](./docs/images/20-admin-baseinfo.png)

**Operation logs** — annotation-driven audit: operator, duration, request parameters and stack traces:

![Operation logs](./docs/images/21-admin-logs.png)

**Login locks** — per-account and per-IP failure counters with remaining time and one-click unlock:

![Login locks](./docs/images/22-admin-login-locks.png)

</details>

### Common pages

**Login** — username / password login; repeated failures trigger a temporary lock:

![Login](./docs/images/01-login.png)

**Public notices** — the notice center for students and teachers, with unread marks, "unread only" and "mark all read":

![Public notices](./docs/images/23-common-notices.png)

**Message center** — internal notices for announcements, grade publishing and evaluation moderation, filtered by all / unread / read:

![Message center](./docs/images/24-common-messages.png)

> One more common page exists: "Profile" (profile maintenance and password change).

---

## Current Status

The framework, infrastructure and all business modules are complete. The **enrollment** module
(8 result-maintenance methods, including admin-assisted enrollment) and the **grade** module
(6 methods, including input, publishing and revoking) are **fully implemented**.
Their controllers inject services directly and are ready for integration testing.

Enrollment works as **wish submission + unified draw**: students submit wishes (order + points),
the draw runs once after the deadline, and static adjustment covers zero-hit students.
Seats are written once during the draw; remaining capacity is derived from the database.

| Module | Status | Notes |
| --- | --- | --- |
| Auth & Profile | ✅ Ready | JWT login, authorization, password management |
| Course Management | ✅ Ready | Course CRUD, scheduling, conflict checks, statistics, selected-count recount |
| Student / Teacher Management | ✅ Ready | Profile and account management, admin-assisted enrollment |
| Base Info / Semester / Notice / Log | ✅ Ready | Full academic administration |
| **Wish + Lottery** | ✅ **Ready** | Wish submission (points budget + adjustment), server-side pre-check, popularity snapshot, two-round draw, public seed for re-computation, R1 drop / R2 lock, result review by semester/round (history read-only), admin phase console and batch report, my selections & drop, count recount |
| **Grade** | ✅ **Ready** | Grade page, input sheet, report & GPA statistics, batch input, publishing and revoking |
| **Course Evaluation** | ✅ **Ready** | Student submission, teacher view, admin moderation & statistics |
| **Student Mini Program** | ✅ **Ready** | Evaluation, timetable and grade queries (native WeChat Mini Program) |

> The **Course Evaluation** module (student rating of teaching) is fully implemented across
> backend and frontend. See
> [Implementation Notes § 4](./docs/功能实现说明.md#4-教学评价模块) and
> [API Reference § 13-15](./docs/接口文档.md#13-教学评价).
>
> **Wish + lottery** is fully implemented (student wish page, result page, admin console).
> See [Implementation Notes 2.7](./docs/功能实现说明.md#27-志愿--抽签模块lottery) and
> [API Reference 20](./docs/接口文档.md#20-志愿填报与抽签). Lottery awards are written into
> `course_selection`, so timetable, grades and teacher rosters need no changes.
>
> A **student WeChat Mini Program** (`miniprogram/`) is also provided, reusing the existing
> backend APIs with no additional backend endpoints. See [Mini Program README](./miniprogram/README.md).
> The mini program does not yet cover wish/lottery (web only).

👉 **Business rules and acceptance checklist: [Implementation Notes](./docs/功能实现说明.md)**

---

## Core Features

- **Wish + lottery** — wish submission is lock-free; after the deadline a single-writer draw runs on a database snapshot. Student-centric allocation, multiple wins per student, conflict/credit checks, static adjustment for zero-hit students, R1 drop / R2 final. Every batch stores its seed and per-wish outcome for independent re-computation.
- **Zero contention on seats** — seats are written once during the draw; remaining capacity is derived as `max_capacity - selected_count`, so there is no concurrent decrement and no duplicate cache.
- **Automatic time-conflict detection** — four-dimension overlap check (day of week + sections + weeks + odd/even week), shared by wish pre-check and admin-assisted enrollment.
- **Consistency fallback** — a job runs every 5 minutes, recounting `course.selected_count` from `course_selection` and fixing any drift; admins can also trigger it manually.
- **Credit limit control** — enforces a per-semester total credit cap.
- **JWT stateless authentication** — tokens stored in a Redis whitelist for server-side revocation and sliding renewal.
- **Login protection** — consecutive failure lockout, bcrypt password hashing, forced re-login after password change.
- **Course evaluation (teaching rating)** — four-dimension scoring with anonymous protection, moderation flow and statistics.
- **Full academic administration** — departments, majors, classrooms, semesters, courses, notices and logs.
- **Operation log auditing** — annotation-driven `@OperationLog` with AOP and async persistence.
- **Unified response & exception handling** — global `Result` structure with `@RestControllerAdvice`.
- **One-command containerized deployment** — `docker-compose.yml` brings up MySQL, Redis, backend and frontend.

---

## Tech Stack

### Backend

| Component | Version | Description |
| --- | --- | --- |
| Java | 21 | LTS runtime |
| Spring Boot | 3.3.5 | Core framework |
| Spring Security | 6.x | Authentication & authorization |
| MyBatis-Plus | 3.5.7 | ORM, pagination, optimistic lock, logical delete |
| MySQL | 8.0 | Business data storage |
| Redis | 7.x | Token whitelist, draw lock, popularity snapshot |
| JJWT | 0.12.6 | JWT issuing & parsing |
| Knife4j | 4.5.0 | OpenAPI 3 documentation |
| Hutool | 5.8.32 | Utility library |
| Lombok | 1.18.34 | Boilerplate reduction |

### Frontend

| Component | Version | Description |
| --- | --- | --- |
| Vue | 3.5 | Composition API |
| Vite | 5.4 | Build tool |
| Element Plus | 2.8 | UI component library |
| Pinia | 2.2 | State management |
| Vue Router | 4.4 | Routing & route guards |
| Axios | 1.7 | HTTP client wrapper |
| ECharts | 5.5 | Data visualization |
| Day.js | 1.11 | Date utilities |

### Mini Program

| Component | Description |
| --- | --- |
| Native WeChat Mini Program | WXML / WXSS / JS, no build tooling required |
| Base Library | 3.5.5+ |

### Deployment

Docker, Docker Compose, Nginx

---

## Architecture

```
┌──────────────────────────────────────────────────────────────┐
│                       Browser / Client                        │
└──────────────────────────────┬───────────────────────────────┘
                               │ HTTP (JWT)
┌──────────────────────────────▼───────────────────────────────┐
│                  Vue 3 Frontend (served by Nginx)             │
│  Element Plus · Pinia · Vue Router · Axios · ECharts          │
└──────────────────────────────┬───────────────────────────────┘
                               │ /api/** reverse proxy
┌──────────────────────────────▼───────────────────────────────┐
│                    Spring Boot 3 Backend                      │
│ ┌────────────┬────────────┬────────────┬──────────────────┐  │
│ │ Controller │  Service   │   Mapper   │ Security / AOP   │  │
│ └────────────┴─────┬──────┴─────┬──────┴──────────────────┘  │
└──────────┬─────────┼────────────┼─────────────────────────────┘
           │         │            │
   ┌───────▼──────┐  │   ┌────────▼────────┐
   │  MySQL 8.0   │  └───│     Redis 7     │
   │  Persistence │      │ Atomic / Cache  │
   └──────────────┘      └─────────────────┘
```

### Backend Layers

| Layer | Package | Responsibility |
| --- | --- | --- |
| Controller | `controller` | Validation, role annotation, response assembly |
| Service | `service` / `service.impl` | Business orchestration, transactions, caching, concurrency |
| Mapper | `mapper` + `resources/mapper` | Data access (XML for complex queries) |
| Entity | `entity` | Database table mapping |
| Transport | `dto` / `vo` | Request & response isolation |
| Security | `security` | JWT, authentication filter, context utilities |
| Aspect | `aspect` | Operation logging, performance observation |
| Config | `config` | Security, Redis, MyBatis-Plus, async, docs |
| Task | `task` | Scheduled consistency reconciliation |

---

## Quick Start

### Requirements

| Dependency | Minimum Version |
| --- | --- |
| JDK | 21 |
| Maven | 3.8+ |
| Node.js | 18+ |
| MySQL | 8.0+ |
| Redis | 6.0+ |

### Option 1: Docker Compose (Recommended)

```bash
# First run: create .env from the template and fill in strong secrets
#   MYSQL_ROOT_PASSWORD / REDIS_PASSWORD / JWT_SECRET (JWT_SECRET must be >= 32 bytes)
cp .env.example .env

docker compose up -d --build
docker compose ps
docker compose logs -f backend
```

Access points:

| Service | URL |
| --- | --- |
| Frontend | http://localhost |
| Backend API | http://localhost:8080/api |
| API Docs | http://localhost:8080/api/doc.html |

> `schema.sql` and `data.sql` are executed automatically on first MySQL startup.

### Option 2: Local Development

#### 1. Initialize database

```bash
mysql -uroot -p < backend/src/main/resources/db/schema.sql
mysql -uroot -p < backend/src/main/resources/db/data.sql
```

#### 2. Start Redis

```bash
redis-server
```

#### 3. Start backend

Update the datasource credentials in `backend/src/main/resources/application-dev.yml`
(the default active profiles are `dev,local`; you can override them locally in
`backend/src/main/resources/application-local.yml` instead of editing shared config), then:

```bash
cd backend
mvn clean compile
mvn spring-boot:run
```

#### 4. Start frontend

```bash
cd frontend
npm install
npm run dev
```

The dev server runs at http://localhost:5174 and proxies `/api` to `http://localhost:8080`.

#### 5. Build for production

```bash
cd backend && mvn clean package -DskipTests   # -> backend/target/college-elective-system.jar
cd frontend && npm run build                  # -> frontend/dist
```

---

## Project Structure

```
CollegeElectiveSystem/
├── backend/                                 # Backend service
│   ├── Dockerfile
│   ├── pom.xml
│   └── src/main/
│       ├── java/com/college/elective/
│       │   ├── CollegeElectiveApplication.java
│       │   ├── aspect/            # Operation log aspect & annotation
│       │   ├── common/            # Result, exceptions, constants, Redis keys
│       │   ├── config/            # Security / Redis / MyBatis-Plus / async / OpenAPI
│       │   ├── controller/        # REST endpoints
│       │   ├── dto/               # Request objects
│       │   ├── entity/            # DB entities
│       │   ├── interceptor/       # Request timing interceptor
│       │   ├── mapper/            # MyBatis-Plus mappers
│       │   ├── security/          # JWT & security context
│       │   ├── service/           # Business interfaces & implementations
│       │   ├── task/              # Scheduled tasks
│       │   └── vo/                # View objects
│       └── resources/
│           ├── application*.yml   # Multi-environment config
│           ├── logback-spring.xml
│           ├── db/                # schema.sql / data.sql
│           ├── lua/               # Login-fail counter / safe lock release
│           └── mapper/            # MyBatis XML
├── frontend/                                # Frontend project
│   ├── Dockerfile
│   ├── nginx.conf
│   ├── vite.config.js
│   └── src/
│       ├── api/            # API wrappers
│       ├── layout/         # Layout, sidebar, navbar
│       ├── router/         # Routes & guards
│       ├── store/          # Pinia stores
│       ├── styles/         # Global styles & variables
│       ├── utils/          # Request wrapper, dictionaries, token storage
│       └── views/          # Pages
├── miniprogram/                             # Student WeChat Mini Program (native)
│   ├── README.md                           # Setup instructions
│   ├── app.js / app.json / app.wxss        # Entry, page registry, global styles
│   ├── config/index.js                     # baseUrl & cache keys (change before deploy)
│   ├── styles/                             # Skeleton-screen styles (global @import)
│   ├── utils/                              # request wrapper, dictionaries, share, subscribe
│   ├── api/                                # auth / common / review / student / wx
│   └── pages/                              # login, review (5 pages), timetable, grade, notice, mine
├── docs/                                    # Documentation
├── docker-compose.yml
├── README.md
└── README.en.md
```

---

## Student Mini Program

`miniprogram/` is a **student-facing native WeChat Mini Program** that reuses the existing
backend APIs — no additional service needs to be deployed.

| Page | Features |
| --- | --- |
| Pending Evaluations (home) | Card list, reviewed counter, semester filter |
| Write Evaluation | Four-dimension star rating (half-star), quick tags, anonymous toggle, confirmation |
| My Evaluations | Edit submitted evaluations within the review window (withdrawal is not supported) |
| Course Evaluations | Average score, four-dimension bars, anonymous details (infinite scroll) |
| Evaluation Trends | Radar chart of the four dimensions + per-semester line chart (hand-drawn on Canvas, no third-party library) |
| Public Notices | Notice list with unread dots, "unread only" and "mark all read"; tap to expand |
| My Timetable | Grouped by weekday with sections, weeks and location |
| My Grades | Total / earned credits, average score, GPA + detail list |
| Profile | User info, feature entries, sign out |

**How to run**: open the `miniprogram` folder with WeChat DevTools, pick "test account" as AppID,
and enable *"Skip domain validation"* under local settings. The API base URL is configured in
`miniprogram/config/index.js`.

> Full instructions: [Mini Program README](./miniprogram/README.md).
> Capabilities requiring backend support (WeChat login, subscription messages) are documented in
> [Implementation Notes § 4.7.1](./docs/功能实现说明.md#471-小程序增强能力已实现).

---

## Database Design

**22 tables** in total. See `backend/src/main/resources/db/schema.sql` for full DDL.

| Table | Description | Key Constraints |
| --- | --- | --- |
| `sys_user` | System users | `username` unique |
| `department` | Departments | `dept_code` unique |
| `major` | Majors | `major_code` unique |
| `student` | Student profile | `stu_no` unique, `user_id` unique |
| `teacher` | Teacher profile | `teacher_no` unique, `user_id` unique |
| `semester` | Semesters & selection windows | `semester_code` unique, `is_current` flag |
| `classroom` | Classrooms | `room_no` unique |
| `course` | Courses | `(course_code, semester_id)` unique, `version` optimistic lock |
| `course_schedule` | Course schedules | index `(semester_id, day_of_week)` |
| `course_selection` | Enrollment records (lottery / adjustment / admin-assisted) | `(student_id, course_id, semester_id)` unique; `lottery_round` / `drop_locked` mark lottery origin and no-drop |
| `course_wish` | Lottery wishes (per-round draft) | `(student_id, course_id, semester_id, round_no)` unique; physically deleted |
| `lottery_batch` | Draw batches (seed & stats) | `(semester_id, round_no, attempt_no)` unique; rerun/revert only changes status, history retained |
| `lottery_batch_snapshot` | Draw input snapshot (courses/students/wishes) | one per batch, gzip + SHA-256, supports independent re-computation |
| `lottery_result` | Per-wish hit/miss reasons | indexes `(batch_id, student_id)`, `(batch_id, course_id)` |
| `course_grade` | Grades | `selection_id` unique |
| `notice` | Notices | index `(status, publish_time)` |
| `sys_log` | Operation logs | time-based archiving |
| `course_review` | Course evaluations | `selection_id` unique (one review per enrollment) |
| `user_wx_bind` | WeChat identity binding (mini program) | `(wx_appid, open_id)` unique; `user_id` unique |
| `message_subscribe` | Remaining subscribe-message quota (mini program) | `(user_id, scene)` unique |
| `message_notice` | In-app messages (point-to-point) | Index `(receiver_id, read_flag)` for unread counts |

### Notes

- **Logical delete** — all tables except `sys_log` and `course_review` use a `deleted` column
  handled by MyBatis-Plus.
- **Optimistic lock** — `course.version` guards concurrent course updates.
- **Lottery phase** — `semester.lottery_phase` (IDLE → R1_* → R2_* → CLOSED) alone decides
  what students may do; `selection_mode` is kept only for schema compatibility (always `LOTTERY` here).
- **Reproducible draw** — `lottery_batch.seed` is published to students; together with the wish
  snapshot it allows independent re-computation. `lottery_result` stores each wish's outcome,
  reason and rank.
- **Grade formula** — `total_score = usual_score × 0.3 + exam_score × 0.7`, GPA on a 4.0 scale.
- **Evaluation uniqueness** — `course_review.selection_id` is unique, so retaking a course
  produces an independent evaluation. Reviews are **physically deleted**, otherwise the
  unique key would block resubmission.

---

## API Documentation

Powered by **Knife4j** (available in the `dev` profile):

- Knife4j UI: http://localhost:8080/api/doc.html
- OpenAPI JSON: http://localhost:8080/api/v3/api-docs

Use the **Authorize** button and paste the `token` returned by the login API to test secured endpoints.

> ⚠️ In the `prod` profile both endpoints are disabled
> (`springdoc.api-docs.enabled=false`); use `GET /api/health` for liveness checks instead.

### Endpoint Groups

| No. | Group | Prefix | Access |
| --- | --- | --- | --- |
| 01 | Auth & Profile | `/auth/**` | Public / Authenticated |
| 02 | Student Enrollment | `/student/**` | STUDENT |
| 03 | Student Grades | `/student/grades/**` | STUDENT |
| 04 | Teacher Workbench | `/teacher/**` | TEACHER |
| 05 | Course Management | `/admin/courses/**` | ADMIN |
| 06 | Student Management | `/admin/students/**` | ADMIN |
| 07 | Teacher Management | `/admin/teachers/**` | ADMIN |
| 08 | Base Info | `/admin/departments`, `/admin/majors`, `/admin/classrooms` | ADMIN |
| 09 | Semester Management | `/admin/semesters/**` | ADMIN |
| 10 | Notice Management | `/admin/notices/**` | ADMIN |
| 11 | System Management | `/admin/system/**` | ADMIN |
| 12 | Common | `/common/**` | Authenticated |
| 13 | Student Evaluations | `/student/reviews/**`, `/student/courses/{id}/review-summary` | STUDENT |
| 14 | Teacher Evaluations | `/teacher/reviews/**`, `/teacher/courses/{id}/reviews` | TEACHER |
| 15 | Evaluation Admin | `/admin/reviews/**` | ADMIN |
| 16 | Student Wish & Lottery | `/student/lottery/**` | STUDENT |
| 17 | Lottery Admin | `/admin/lottery/**`, `/admin/semesters/{id}/lottery/**` | ADMIN |

### Unified Response

```json
{
  "code": 200,
  "message": "操作成功",
  "data": {},
  "timestamp": "2026-09-11 10:30:00",
  "success": true
}
```

| Code | Meaning |
| --- | --- |
| 200 | Success |
| 400 | Validation failed |
| 401 | Unauthenticated / token expired |
| 403 | Forbidden |
| 2001-2009 | User & permission errors |
| 3001-3019 | Course, enrollment & lottery errors (3013 result locked, 3014 invalid phase, 3015 wish not found, 3016 limit exceeded, 3017 batch not found, 3018 semester archived, 3019 course already completed) |
| 4001-4004 | Grade errors |
| 5001-5005 | System & data errors |
| 6001-6006 | Course evaluation errors (6006: evaluation window closed) |
| 7001-7006 | WeChat mini program errors |

---

## Concurrency Strategy

Enrollment works as **wish submission + unified draw**: students submit ranked wishes during the
window, and seats are allocated once after the deadline, then published in two rounds.

### 1. One Enrollment Cycle

```
① Admin opens R1 (lottery_phase = R1_COLLECTING)
        ↓
② Students submit wishes during the window (idempotent upsert, no lock, no contention)
        ↓
③ Admin locks submission (R1_LOCKED)
        ↓
④ Admin runs the draw (R1_DRAWING): DB snapshot → in-memory allocation → single transaction
        ↓
⑤ Admin publishes (R1_PUBLISHED): R1 drop window opens
        ↓
⑥ R2 re-runs for remaining seats; R2_PUBLISHED is final (no drop)
```

### 2. Seat Accounting

```sql
remaining = max_capacity - selected_count      -- never negative
```

`selected_count` is maintained in-transaction by the draw, drops and admin-assisted enrollment.
It is recounted once after publishing and can be triggered any time via
`POST /admin/courses/selection/sync`.

> No Redis copy of capacity is kept: the draw writes seats once, so a cache would only add
> a second, diverging source of truth.

### 3. Conflict Rules

Two schedules conflict only when ALL conditions hold:

1. Same day of week;
2. Section ranges overlap (`startA ≤ endB && endA ≥ startB`);
3. Week ranges overlap;
4. Week types compatible (weekly conflicts with anything; odd vs even only conflicts on shared parity weeks).

Shared by wish pre-check and admin-assisted enrollment (`ScheduleConflictUtils`).

### 4. Redis Usage

| Redis Key | Type | Purpose |
| --- | --- | --- |
| `elective:selection:switch` | String | Enrollment switch (`on` / `off`) |
| `elective:auth:token:{userId}` | String | Token whitelist |
| `elective:lottery:draw:lock:{semesterId}:{round}` | String | Single-writer draw lock (10 min) |
| `elective:lottery:hot:{semesterId}:{round}` | String(JSON) | Popularity snapshot (2 h) |

### 5. Wish + Lottery (LOTTERY mode)

#### 5.1 Phase state machine

```
IDLE
 └─ open R1 → R1_COLLECTING ─ lock → R1_LOCKED ─ draw → R1_DRAWING ─ publish → R1_PUBLISHED
                                                                                 │ (drop window)
                                                                                 └─ open R2 → R2_COLLECTING
                                                                                               └─ … → R2_PUBLISHED (final)
```

In the default `AUTO` mode, the first phase query after the wish deadline advances the round
(lock → draw → publish) under a Redis lock; in `MANUAL` mode every transition is triggered by an
administrator. Once `CLOSED`, published results remain reviewable by semester/round (read-only).

#### 5.2 Why seats live only in the database

The seat source is `course.max_capacity - COUNT(course_selection.status = 1)` (a database snapshot).
Seats are decremented in memory during the draw and written once, so no second copy is needed —
a Redis counter would only introduce a diverging source of truth.

#### 5.3 Allocation rules

1. **Student-centric allocation**: students are sorted by weight (`MIXED` = points → earned credits →
   `HMAC-SHA256(seed, studentId)`) and processed once, avoiding the deadlock-prone course-rotation model.
2. **Priority is intra-student**: wish #1 beats wish #2 for the same student; one student may win
   multiple courses (no break).
3. **Hard constraints**: no time conflict with locked/allocated courses, credit cap, no duplicate
   occupancy, already-selected courses excluded, cancelled courses recorded as `COURSE_CANCELLED`.
4. **Soft constraints**: conflicts between wishes are warnings only — otherwise "if A fails, fall back
   to B" would be impossible.
5. **Adjustment**: only zero-hit students who accept it, restricted to the same course type and
   department (or public courses), still subject to conflict and credit checks.
6. **No over-issuance**: seats decrement in memory and are not released before persistence.

#### 5.4 Persistence and reruns

- `lottery_result` rows are batch-inserted 500 at a time.
- Awards are written to `course_selection` with "update if exists, insert otherwise" to avoid the
  unique key still held by logically-deleted rows.
- Before a rerun, current-round `select_type in (3,4)` rows are reset to dropped and the old batch is
  marked `SUPERSEDED` (batch and result rows are retained), making reruns idempotent and traceable.
- A Redis single-writer lock guards the draw; on failure the phase rolls back to `*_LOCKED`.

#### 5.5 Fairness and verifiability

- Submission time does **not** affect weight; any time within the window is equivalent.
- `lottery_batch.seed` is published so third parties can re-compute the result from the wish snapshot.
- Each wish keeps its outcome, reason and rank — no black box.
- Popularity shows raw counts and coarse bands only (no ranking, hit rate or percentage), with the
  aggregate snapshot cached for 2 hours to dampen herd behaviour.

Detailed design: [Architecture 5.7](./docs/架构设计.md), [Implementation Notes 2.7](./docs/功能实现说明.md#27-志愿--抽签模块lottery),
[API Reference 20](./docs/接口文档.md#20-志愿填报与抽签).

---

## Demo Accounts

Seeded via `data.sql`. **All initial passwords are `123456`.**

| Role | Username | Password |
| --- | --- | --- |
| ADMIN | `admin` | `123456` |
| TEACHER | `T2026001` | `123456` |
| TEACHER | `T2026002` | `123456` |
| TEACHER | `T2026003` | `123456` |
| TEACHER | `T2026004` | `123456` |
| TEACHER | `T2026005` | `123456` |
| STUDENT | `2026010101` | `123456` |
| STUDENT | `2026010102` | `123456` |
| STUDENT | `2026010201` | `123456` |
| STUDENT | `2026020101` | `123456` |
| STUDENT | `2026030101` | `123456` |

> Seed passwords use the `{noop}` prefix for quick onboarding.
> Accounts created via the admin console use **bcrypt**.
> **Change all default credentials and override `JWT_SECRET` in production.**

---

## FAQ

<details>
<summary><b>1. "Selection channel is closed" on enrolling?</b></summary>

Check three things:
- `elective.selection.enabled` is `true`;
- The Redis key `elective:selection:switch` is not `off`;
- The current semester's selection window covers the current time.
</details>

<details>
<summary><b>2. Student cannot see "course selection"?</b></summary>

The enrollment entry is **Wish Submission**.
If it says "wish submission is not open for the current semester", the semester's
`lottery_phase` is not `R1_COLLECTING` / `R2_COLLECTING` — open the round in the
admin lottery console.
</details>

<details>
<summary><b>3. DB selected count differs from UI?</b></summary>

Redis holds the real-time capacity while the DB count is a fallback.
Auto-reconciliation runs every 5 minutes, or call `POST /admin/courses/selection/sync`.
</details>

<details>
<summary><b>4. Kicked back to login after refresh?</b></summary>

Tokens expire after 2 hours (`elective.jwt.expire-seconds`) and are stored in a Redis whitelist.
Clearing Redis or losing Redis data invalidates tokens. Also ensure clock synchronization.
</details>

<details>
<summary><b>5. Frontend dev server returns 404?</b></summary>

Verify `VITE_PROXY_TARGET` in `frontend/.env.development` points to the correct backend address,
and that `server.servlet.context-path` is `/api`.
</details>

<details>
<summary><b>6. Maven "cannot find symbol" for Lombok-generated methods?</b></summary>

Ensure `annotationProcessorPaths` includes Lombok in `pom.xml` and that annotation processing
is enabled in your IDE.
</details>

---

## Contributing

1. Fork the repository
2. Create a `Feat_xxx` branch
3. Commit your changes
4. Open a Pull Request

---

## License

Released under the [MIT + No Capture License (MITNC-1.1)](./LICENSE): MIT-style terms for everyone except the Excluded Parties defined in Section 2.

## Related Documents

- [Implementation Notes](./docs/功能实现说明.md) — enrollment & grade business rules, course evaluation reference
- [Architecture Design](./docs/架构设计.md)
- [Database Design](./docs/数据库设计.md)
- [API Reference](./docs/接口文档.md)
- [Deployment Guide](./docs/部署运维.md)
- [Development Guide](./docs/开发指南.md)
- [Mini Program README](./miniprogram/README.md)
- [中文文档](./README.md)
