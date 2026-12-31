# CollegeElectiveSystem · College Elective Course Management System

> A college elective course management system built with **Spring Boot 3 + Vue 3 + Redis**.
> It supports student course enrollment/withdrawal, teacher course & grade management, and
> administrative academic affairs management. **Redis + Lua scripts** are used for high-concurrency
> course selection to prevent over-enrollment, with automatic class-time conflict detection.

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

The system serves three roles — **Student / Teacher / Admin** — covering course enrollment,
scheduling, grading, course evaluation, notices and academic statistics. It focuses on solving the
**over-enrollment problem caused by high-concurrency course grabbing**, and provides
**automatic class-time conflict detection**.

| Role | Capabilities |
| --- | --- |
| **STUDENT** | Browse courses, enroll / withdraw, view personal timetable, view grades & GPA, submit course evaluations, read notices |
| **TEACHER** | View teaching courses, view student rosters, input / publish / revoke grades, view teaching timetable, view evaluations of own courses, read notices |
| **ADMIN** | Course & schedule management, student/teacher management, departments/majors/classrooms, semesters & selection windows, notices, operation logs, selection switch & cache preloading, evaluation moderation & statistics |

---

## Screenshots

> All images below are **actual runtime screenshots** (connected to a real database and Redis), not mockups.
>
> GIFs are **feature-flow demos recorded on an earlier build**; for the latest UI details, refer to the static screenshots and the current code.

### Demos

**Enrollment Center** — course list, remaining quota and selection-window validation:

![Enrollment Center](./docs/images/00-selection-flow.gif)

**Timetable** — weekly schedule rendering; click a course card to view details:

![Timetable](./docs/images/00-timetable-detail.gif)

**Admin Dashboard** — charts and live statistics:

![Admin Dashboard](./docs/images/00-admin-dashboard.gif)

### Pages

**Login**

![Login](./docs/images/01-login.png)

**Admin · Dashboard**

![Admin Dashboard](./docs/images/02-admin-dashboard.png)

**Admin · Semester & Enrollment Settings**

![Semester Management](./docs/images/03-admin-semesters.png)

**Admin · Course Management**

![Course Management](./docs/images/04-admin-courses.png)

**Admin · Evaluation Management**

![Evaluation Management](./docs/images/05-admin-reviews.png)

**Admin · Operation Logs**

![Operation Logs](./docs/images/06-admin-logs.png)

**Student · Enrollment Center**

![Enrollment Center](./docs/images/07-student-courses.png)

**Student · Timetable**

![Timetable](./docs/images/08-student-timetable.png)

**Student · Grades**

![Grades](./docs/images/09-student-grades.png)

**Teacher · My Courses**

![Teacher Courses](./docs/images/11-teacher-workbench.png)

<details>
<summary>More screenshots (course evaluation)</summary>

**Student · Evaluations**

![Student Evaluations](./docs/images/10-student-reviews.png)

**Teacher · Evaluation Analysis**

![Teacher Evaluation Analysis](./docs/images/12-teacher-reviews.png)

</details>

---

## Current Status

The framework, infrastructure and all business modules are complete. Both the **enrollment** module
(17 methods, including admin-assisted enrollment, queue throttling and count sync) and the **grade** module
(9 methods, including input, publishing, revoking, single-grade correction and import) are **fully implemented**.
Their controllers inject services directly and are ready for integration testing.

| Module | Status | Notes |
| --- | --- | --- |
| Auth & Profile | ✅ Ready | JWT login, authorization, password management |
| Course Management | ✅ Ready | Course CRUD, scheduling, conflict checks, statistics, cache preload |
| Student / Teacher Management | ✅ Ready | Profile and account management, admin-assisted enrollment |
| Base Info / Semester / Notice / Log | ✅ Ready | Full academic administration |
| **Enrollment** | ✅ **Ready** | Enroll / withdraw (Redis Lua reservation + cache refill + DB rollback), course browsing, conflict pre-check, my selections, cache preload, count sync, admin-assisted enrollment |
| **Grade** | ✅ **Ready** | Grade page, input sheet, report & GPA statistics, batch input, publishing/revoking, single-grade correction with audit trail, Excel import/export |
| **Course Evaluation** | ✅ **Ready** | Evaluation window, review-before-view, student submission, teacher view, admin moderation & statistics |
| **Student Mini Program** | ✅ **Ready** | Evaluation, timetable and grade queries (native WeChat Mini Program) |

> The **Course Evaluation** module (student rating of teaching) is fully implemented across
> backend and frontend. See
> [Implementation Notes § 4](./docs/功能实现说明.md#4-教学评价模块) and
> [API Reference § 13-15](./docs/接口文档.md#13-教学评价).
>
> A **student WeChat Mini Program** (`miniprogram/`) is also provided, reusing the existing
> backend APIs with no additional backend endpoints. See [Mini Program README](./miniprogram/README.md).

👉 **Business rules and acceptance checklist: [Implementation Notes](./docs/功能实现说明.md)**

---

## Core Features

- **High-concurrency safe enrollment** — Redis + Lua performs duplicate-check, capacity check, decrement and record insertion atomically; a failed DB write rolls the reservation back.
- **Automatic time-conflict detection** — four-dimension overlap check (day of week + sections + weeks + odd/even week).
- **Cache preloading & refill** — one-click cache preloading, plus `SETNX` lock + spin-wait refill when a capacity key is missing, avoiding a burst of "cache not ready" failures on the first enrollment day.
- **Consistency fallback** — a job runs every 5 minutes, comparing DB counts, Redis capacity and the Redis selected-student set, and fixes any drift it finds.
- **Credit limit control** — enforces a per-semester total credit cap.
- **Evaluation window & review-before-view** — semesters can define evaluation start/end (unset = unrestricted); students must submit their own review before viewing peers' details, and course reviews open only after the window ends.
- **Grade publish/revoke/correction trail** — whole-course revoke and single-grade correction are separated; corrections record before/after scores, reason and operator.
- **Excel import/export & batch operations** — template-based import for courses, students, teachers, departments, majors and classrooms; exported files can be re-imported; lists support batch enable/disable, delete and password reset with per-row failure reasons.
- **JWT stateless authentication** — tokens stored in a Redis whitelist for server-side revocation and sliding renewal.
- **Login protection** — dual-dimension (account + source IP) failure counters and temporary lockout, bcrypt password hashing, forced re-login after password change, admin-side lock inspection and release.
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
| Redis | 7.x | Atomic enrollment, cache, token whitelist |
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

Update the datasource credentials in `backend/src/main/resources/application-dev.yml`, then:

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
│           ├── lua/               # Enrollment Lua scripts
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
| My Evaluations | Edit and withdraw submitted evaluations |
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

**17 tables** in total. See `backend/src/main/resources/db/schema.sql` for full DDL.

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
| `course_selection` | Enrollment records | `(student_id, course_id, semester_id)` unique |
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
| 3001-3012, 3019 | Course & enrollment errors (3019: finished course cannot be re-added) |
| 4001-4004 | Grade errors |
| 5001-5006 | System & data errors (5005: current semester unset, 5006: concurrent modification) |
| 6001-6006 | Course evaluation errors (6006: evaluation window closed) |
| 7001-7006 | WeChat mini program errors |

---

## Concurrency Strategy

### 1. Atomic Redis Reservation

`backend/src/main/resources/lua/select_course.lua`:

```lua
local capacity = redis.call('GET', KEYS[1])
if capacity == false then return 3 end                          -- cache not ready
if redis.call('SISMEMBER', KEYS[2], ARGV[1]) == 1 then
    return 1                                                     -- already selected
end
if tonumber(capacity) <= 0 then return 2 end                     -- full
redis.call('DECR', KEYS[1])
redis.call('SADD', KEYS[2], ARGV[1])
return 0                                                         -- reserved
```

Because Redis executes Lua scripts single-threaded, the duplicate check, capacity check,
decrement and record insertion become one atomic operation, eliminating over-enrollment.

| Redis Key | Type | Purpose |
| --- | --- | --- |
| `elective:course:capacity:{courseId}` | String | Remaining capacity |
| `elective:course:selected:{courseId}` | Set | Selected student IDs |
| `elective:selection:switch` | String | Global selection switch |
| `elective:auth:token:{userId}` | String | Token whitelist |

### 2. Enrollment Flow

```
① Check selection switch & time window
        ↓
② Check course status
        ↓
③ Check credit limit
        ↓
④ Pre-check time conflicts against selected courses
        ↓
⑤ Execute Lua script (atomic Redis reservation)
        ↓
⑥ Persist enrollment record (transaction)
        ↓
⑦ Sync database selected_count
        ↓
   Any failure → roll back the Redis reservation
```

### 3. Conflict Rules

Two schedules conflict only when ALL conditions hold:

1. Same day of week;
2. Section ranges overlap (`startA ≤ endB && endA ≥ startB`);
3. Week ranges overlap;
4. Week types compatible (weekly conflicts with anything; odd vs even only conflicts on shared parity weeks).

### 4. Preloading & Reconciliation

- **Preload** — `POST /admin/courses/cache/preload` writes capacity and selected sets into Redis.
- **Lazy load** — if the cache is missing, the service rebuilds it from the database under a lock.
- **Reconcile** — `SelectionSyncTask` runs every 5 minutes by default.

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
<summary><b>2. "Course cache not ready"?</b></summary>

The Redis capacity key is missing. The system normally rebuilds it automatically;
if the error persists, verify Redis connectivity and trigger cache preloading.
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
