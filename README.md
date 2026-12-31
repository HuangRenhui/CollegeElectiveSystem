# CollegeElectiveSystem · 高校选修课管理系统

> 基于 **Spring Boot 3 + Vue 3 + Redis** 的高校选修课管理系统。
> 支持学生志愿填报与抽签选课、教师课程管理与成绩录入、管理员教务管理。

**选课采用「志愿填报 + 统一抽签」**：学生在填报期内提交志愿（志愿序 + 点数），
截止后由后台一次性批算名额，R1 公布后可退选、R2 结果锁定。
名额在分配时一次性写定，运行期没有并发扣减，也不需要缓存余量；
抽签批次公开 seed，配合志愿快照可独立复算。

[![Java](https://img.shields.io/badge/Java-21-orange)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.3.5-brightgreen)](https://spring.io/projects/spring-boot)
[![Vue](https://img.shields.io/badge/Vue-3.5-42b883)](https://vuejs.org/)
[![Redis](https://img.shields.io/badge/Redis-7.x-dc382d)](https://redis.io/)
[![MySQL](https://img.shields.io/badge/MySQL-8.0-4479a1)](https://www.mysql.com/)
[![License](https://img.shields.io/badge/License-MITNC--1.1-blue)](./LICENSE)

---

## 目录

- [系统展示](#系统展示)
- [当前完成度说明](#-当前完成度说明)
- [项目简介](#项目简介)
- [核心特性](#核心特性)
- [技术栈](#技术栈)
- [系统架构](#系统架构)
- [快速开始](#快速开始)
- [目录结构](#目录结构)
- [学生端小程序](#学生端小程序)
- [数据库设计](#数据库设计)
- [接口文档](#接口文档)
- [选课机制](#选课机制志愿--抽签)
- [账号说明](#账号说明)
- [常见问题](#常见问题)
- [开发规范](#开发规范)
- [参与贡献](#参与贡献)

---

## 系统展示

### 交互动画

**学生 · 志愿填报** —— 浏览课程、调整志愿序与投入点数，右侧实时汇总：

![志愿填报](./docs/images/00-wishes-flow.gif)

**管理员 · 抽签报告** —— 从抽签控制台打开本轮批次，查看 seed、逐课程名额与逐志愿结论：

![抽签报告](./docs/images/00-lottery-report.gif)

**学生 · 课表查看** —— 周课表渲染，点击课程卡片查看上课详情：

![课表](./docs/images/00-timetable-detail.gif)

**管理员 · 数据概览** —— 统计卡片、图表与选课开关：

![数据概览](./docs/images/00-admin-dashboard.gif)

### 学生端

**志愿填报** —— 填报期内按「志愿序 + 投入点数」提交志愿；撞课、超学分等硬约束课程置灰并说明原因，
软约束只提示不阻断，右侧实时汇总点数与志愿数：

![学生志愿填报](./docs/images/02-student-wishes.png)

**抽签结果** —— 中签门数、随机种子（可复制用于复算）、逐志愿投档顺位与未中原因；
支持按学期与轮次回看（本轮结束后仍可查看），R1 公布后可退选，R2 结果为最终结果：

![学生抽签结果](./docs/images/03-student-result.png)

<details>
<summary>更多学生端截图（我的选课、我的课表、我的成绩、教学评价）</summary>

**我的选课** —— 学期 / 状态 / 操作筛选、当前筛选学分合计、退课与查看评价入口：

![我的选课](./docs/images/04-student-selections.png)

**我的课表** —— 9 节次 × 7 天周课表，含周次、节次时间与上课地点：

![学生课表](./docs/images/05-student-timetable.png)

**我的成绩** —— 总学分 / 已获学分 / 平均分 / 平均绩点四项统计与逐门成绩明细：

![学生成绩](./docs/images/06-student-grades.png)

**教学评价** —— 待评价课程与我的评价两个页签，四维星级、快捷标签与匿名提交：

![学生教学评价](./docs/images/07-student-reviews.png)

</details>

### 教师端

**我的授课** —— 按学期查看本人课程与选课进度，每门课直达「学生名单」与「成绩录入」：

![教师授课](./docs/images/08-teacher-workbench.png)

**教学课表** —— 本人全部课程按节次排布，排课冲突一眼可见：

![教学课表](./docs/images/09-teacher-timetable.png)

**成绩录入** —— 总评按 `平时成绩 × 30% + 期末成绩 × 70%` 自动计算；支持批量填充、分页、状态筛选与
「已发布 / 草稿」计数徽标，保存草稿、整门课发布 / 撤回，并对个别学生做**单生更正**（必须填写原因，
改前改后留痕可查，其余学生不受影响）；以及「导出成绩单 → Excel 线下批改 → 导入成绩」的闭环
（导入只回填页面，确认后再保存草稿）：

![成绩录入](./docs/images/10-teacher-grades.png)

<details>
<summary>更多教师端截图（教学评价）</summary>

**教学评价** —— 所授课程的综合平均分、四维得分与参评人数：

![教师教学评价](./docs/images/11-teacher-reviews.png)

</details>

### 管理端

**数据概览** —— 学生 / 教师 / 课程 / 选课 / 院系统计，院系开课分布、成绩分布、热门课程 TOP 10，
以及选课通道开关与填报时间快捷设置：

![管理员数据概览](./docs/images/12-admin-dashboard.png)

**抽签管理** —— 阶段控制台（R1 填报 → 抽签 → 公布 → R2 → 关闭）、选课开关与「重算选课人数」、
批次列表与批次的 seed / 名额分配报告：

![抽签管理](./docs/images/14-admin-lottery.png)

**学期与选课设置** —— 学期起止日期、志愿填报窗口、评价开放时间与「设为当前」：

![学期与选课设置](./docs/images/13-admin-semesters.png)

<details>
<summary>更多管理端截图（课程、学生、教师、评价、公告、基础信息、日志、登录锁定）</summary>

**课程管理** —— 课程增删改查、排课、批量导入导出与「重算选课人数」：

![课程管理](./docs/images/15-admin-courses.png)

**学生管理** —— 学生信息维护、批量导入 / 启用 / 禁用 / 重置密码，以及教务代选与代退选：

![学生管理](./docs/images/16-admin-students.png)

**教师管理** —— 教师信息维护、批量导入、重置密码与账号状态管理：

![教师管理](./docs/images/17-admin-teachers.png)

**评价管理** —— 评价总数 / 已公开 / 已隐藏 / 平均分 / 参评率统计，支持公开、隐藏、删除与批量操作：

![评价管理](./docs/images/18-admin-reviews.png)

**公告管理** —— 置顶、目标角色（学生 / 教师）、发布 / 下架与批量操作：

![公告管理](./docs/images/19-admin-notices.png)

**基础信息** —— 院系、专业、教室三类字典维护，支持批量导入：

![基础信息](./docs/images/20-admin-baseinfo.png)

**操作日志** —— 注解式审计：操作人、耗时、请求参数与异常堆栈：

![操作日志](./docs/images/21-admin-logs.png)

**登录锁定** —— 账号与来源 IP 双维度计数，管理员可查看失败次数、剩余时间并一键解锁：

![登录锁定](./docs/images/22-admin-login-locks.png)

</details>

### 通用页面

**登录页** —— 账号密码登录，连续失败触发临时锁定：

![登录页](./docs/images/01-login.png)

**公共信息** —— 学生与教师的公告中心，未读标记、仅看未读与一键全部已读：

![公共信息](./docs/images/23-common-notices.png)

**消息中心** —— 系统公告、成绩发布、评价审核等站内信，支持全部 / 未读 / 已读筛选：

![消息中心](./docs/images/24-common-messages.png)

> 另有「个人中心」（资料维护、修改密码）页面。

---

## ⚠️ 当前完成度说明

本项目已完成**框架搭建 + 基础设施 + 全部业务模块**。**选课模块**与**成绩模块**
（含录入、发布与撤回）的 Service 均已实现，Controller 已改为直接注入，可直接联调。

> **选课机制**：采用**「志愿 + 抽签」**（两轮填报 + 抽签 + 调剂 + 退选窗口），
> 学生端入口为「志愿填报 / 抽签结果」，管理端入口为「抽签管理」。
> 详见 [功能实现说明文档](./docs/功能实现说明.md)。

| 模块 | 状态 | 说明 |
| --- | --- | --- |
| 认证与个人中心 | ✅ 可用 | JWT 登录、权限、密码管理 |
| 课程管理 | ✅ 可用 | 课程 CRUD、排课、冲突校验、统计、已选人数重算 |
| 学生 / 教师管理 | ✅ 可用 | 信息维护、账号管理、教务代选与代退选 |
| 基础信息 / 学期 / 公告 / 日志 | ✅ 可用 | 教务管理全套能力 |
| **志愿抽签** | ✅ **可用** | 志愿填报（点数额度 + 调剂）、提交前复核、填报热度、两轮抽签、公开 seed 可复算、R1 退选/R2 禁退、结果按学期/轮次回看（往期只读）、管理端阶段控制台与批次报告、我的选课与退选、人数一致性重算 |
| **教务代选 / 代退选** | ✅ **可用** | 抽签结束后的补救：学分、冲突、容量、重复选课校验与抽签共用 |
| **成绩模块** | ✅ **可用** | 成绩分页、录入单、成绩单与绩点统计、批量录入、发布与撤回 |
| **教学评价模块** | ✅ **可用** | 学生提交评价、教师查看评价、管理员审核与统计（前后端均已完成） |
| **学生端小程序** | ✅ **可用** | 教学评价、课表、成绩查询（原生微信小程序，复用后端接口） |

> 前端页面、API 封装、Controller 接口签名与 Swagger 注解均已完整编写。
> 业务异常统一返回 HTTP 200 + `ResultCode` 业务码。
>
> **教学评价模块**（学生评教）已完整实现（学生提交 / 教师查看 / 管理员审核统计），
> 详见 [功能实现说明第 4 节](./docs/功能实现说明.md#4-教学评价模块)
> 与 [接口文档第 13-15 节](./docs/接口文档.md#13-教学评价)。
>
> **志愿 + 抽签**已完整实现（学生填报 / 抽签结果 / 管理端控制台），
> 详见 [功能实现说明 2.7](./docs/功能实现说明.md#27-志愿--抽签模块lottery) 与
> [接口文档 20](./docs/接口文档.md#20-志愿填报与抽签)。
> 抽签结果仍写入 `course_selection`，课表 / 成绩 / 教师名单无需任何改造。
>
> 另提供**学生端微信小程序**（`miniprogram/`），支持教学评价、课表与成绩查询，
> 复用后端既有接口，无需额外部部署。详见 [小程序说明](./miniprogram/README.md)。
> 小程序暂未接入志愿抽签（仅 Web 端提供）。

👉 **业务规则与验收清单请查阅 [功能实现说明文档](./docs/功能实现说明.md)**
（包含业务规则、Redis 方案、算法参考与验收清单）

---

## 项目简介

本系统面向高校教务场景，覆盖 **学生 / 教师 / 管理员** 三类角色，提供选课、排课、成绩、
公告与教务统计的全流程能力，并内置 **上课时间冲突自动检测**。

选课采用**志愿填报 + 抽签**：填报期内学生提交志愿（含志愿序与点数），截止后统一抽签。
投档以学生为单位（点数 → 已获学分 → 可复现随机），一人可中多门，
零中签且接受调剂者再按同类课程静态调剂。

### 角色与职责

| 角色 | 主要能力 |
| --- | --- |
| **学生 STUDENT** | 填报志愿与查看抽签结果、我的选课与退选、查看个人课表、查询成绩单与绩点、提交教学评价 |
| **教师 TEACHER** | 查看授课课程、查看学生名单、录入 / 发布 / 撤回 / 更正成绩、查看教学课表、查看本人课程评价 |
| **管理员 ADMIN** | 课程与排课管理、学生管理、教师管理、院系 / 专业 / 教室维护、学期与填报窗口设置、公告发布、操作日志审计、填报开关与已选人数重算、**抽签阶段控制与批次报告**、评价审核与统计 |

> 其中「教务代选」「成绩录入 / 发布」的详细校验规则详见 [功能实现说明文档](./docs/功能实现说明.md)。

---

## 核心特性

- **表结构自动初始化**：开发环境启动时自动检测并创建缺失的数据表，无需手工执行建表脚本；只建表不删数据，重复启动无副作用。
- **志愿 + 抽签**：填报期只写草稿志愿、无锁无竞争；截止后基于数据库快照统一抽签，学生维度投档、一人可中多门、自动撞课/学分校验，零中签者同类调剂；R1 可退选、R2 结果为最终结果。抽签全程留痕（批次、seed、逐志愿结论），可独立复算。
- **名额零竞争**：名额在抽签时一次性写定，余量按数据库口径 `最大容量 - 已选人数` 计算，不存在并发扣减，也不维护多余的缓存副本。
- **时间冲突自动校验**：基于「星期 + 节次 + 周次 + 单双周」四维重叠判定，提交志愿前批量复核、教务代选前复检双重保障。
- **结果自动出**：默认「自动」执行方式，填报截止后第一次有人打开页面即自动完成截止 → 抽签 → 公布；管理员可一键切「手动」逐步执行。
- **人数可重算**：抽签公布后自动重算一次 `course.selected_count`，管理员也可随时一键重算，避免余量展示偏差。
- **学分上限控制**：按学期限制学生可选总学分，超额自动拦截。
- **JWT 无状态认证**：令牌写入 Redis 白名单，支持服务端主动注销；临近过期自动滑动续期。
- **登录安全防护**：连续登录失败锁定、密码 bcrypt 加密、修改密码后强制重新登录。
- **完整的教务管理能力**：院系 / 专业 / 教室 / 学期 / 课程 / 公告 / 日志全覆盖。
- **操作日志审计**：注解式 `@OperationLog` + AOP 异步落库，记录操作人、耗时、参数与异常。
- **统一响应与异常处理**：全局 `Result` 结构 + `@RestControllerAdvice`，前后端约定清晰。
- **一键容器化部署**：提供 `docker-compose.yml`，MySQL、Redis、后端、前端一并拉起。

---

## 技术栈

### 后端

| 组件 | 版本 | 说明 |
| --- | --- | --- |
| Java | 21 | LTS，使用 Text Block、Record 等特性 |
| Spring Boot | 3.3.5 | 基础框架 |
| Spring Security | 6.x | 认证与鉴权 |
| MyBatis-Plus | 3.5.7 | ORM、分页、乐观锁、逻辑删除 |
| MySQL | 8.0 | 业务数据存储 |
| Redis | 7.x | 令牌白名单、抽签锁、热度快照 |
| JJWT | 0.12.6 | JWT 令牌签发与解析 |
| Knife4j | 4.5.0 | OpenAPI 3 接口文档 |
| Hutool | 5.8.32 | 通用工具类 |
| Lombok | 1.18.34 | 简化样板代码 |

### 前端

| 组件 | 版本 | 说明 |
| --- | --- | --- |
| Vue | 3.5 | 组合式 API |
| Vite | 5.4 | 构建工具 |
| Element Plus | 2.8 | UI 组件库 |
| Pinia | 2.2 | 状态管理 |
| Vue Router | 4.4 | 路由与权限守卫 |
| Axios | 1.7 | HTTP 请求封装 |
| ECharts | 5.5 | 数据可视化 |
| Day.js | 1.11 | 时间处理 |

### 小程序

| 组件 | 说明 |
| --- | --- |
| 原生微信小程序 | WXML / WXSS / JS，无构建依赖 |
| 基础库 | 3.5.5+ |

### 部署

Docker、Docker Compose、Nginx

---

## 系统架构

```
┌──────────────────────────────────────────────────────────────┐
│                         浏览器 / 客户端                        │
└──────────────────────────────┬───────────────────────────────┘
                               │ HTTP (JWT)
┌──────────────────────────────▼───────────────────────────────┐
│                    Vue 3 前端（Nginx 托管）                    │
│  Element Plus · Pinia · Vue Router · Axios · ECharts          │
└──────────────────────────────┬───────────────────────────────┘
                               │ /api/** 反向代理
┌──────────────────────────────▼───────────────────────────────┐
│                     Spring Boot 3 后端                        │
│ ┌────────────┬────────────┬────────────┬──────────────────┐  │
│ │ Controller │  Service   │   Mapper   │ Security / AOP   │  │
│ └────────────┴─────┬──────┴─────┬──────┴──────────────────┘  │
└──────────┬─────────┼────────────┼─────────────────────────────┘
           │         │            │
           │         │            └──────────────┐
           │         │                           │
   ┌───────▼──────┐  │                  ┌────────▼────────┐
   │  MySQL 8.0   │  │                  │     Redis 7     │
   │  业务数据持久化 │  │                  │ 令牌/锁/快照     │
   └──────────────┘  └──────────────────┴─────────────────┘
```

### 后端分层

| 层次 | 包路径 | 职责 |
| --- | --- | --- |
| 接口层 | `controller` | 参数校验、权限标注、组装响应 |
| 业务层 | `service` / `service.impl` | 业务编排、事务边界、缓存与并发控制 |
| 持久层 | `mapper` + `resources/mapper` | 数据访问，复杂查询使用 XML |
| 实体层 | `entity` | 数据库表映射 |
| 传输层 | `dto` / `vo` | 入参与出参对象隔离 |
| 安全层 | `security` | JWT 签发解析、认证过滤器、上下文工具 |
| 切面层 | `aspect` | 操作日志、性能观测 |
| 配置层 | `config` | 安全、Redis、MyBatis-Plus、异步、文档等 |
| 抽签执行 | `LotteryServiceImpl` | AUTO 模式由阶段查询触发推进，无调度器 |

---

## 快速开始

### 环境要求

| 依赖 | 最低版本 | 说明 |
| --- | --- | --- |
| JDK | 21 | 后端运行环境 |
| Maven | 3.8+ | 后端构建 |
| Node.js | 18+ | 前端构建 |
| MySQL | 8.0+ | 业务数据库 |
| Redis | 6.0+ | 令牌白名单、抽签锁与热点快照 |

### 方式一：Docker Compose 一键启动（推荐）

```bash
# 首次部署：复制环境变量模板并填写强口令
#   MYSQL_ROOT_PASSWORD / REDIS_PASSWORD / JWT_SECRET（JWT_SECRET 至少 32 字节）
cp .env.example .env

# 在项目根目录执行
docker compose up -d --build

# 查看服务状态
docker compose ps

# 查看后端日志
docker compose logs -f backend
```

启动完成后访问：

| 服务 | 地址 |
| --- | --- |
| 前端页面 | http://localhost |
| 后端接口 | http://localhost:8080/api |
| 接口文档 | http://localhost:8080/api/doc.html |

> MySQL 与 Redis 首次启动会自动执行 `schema.sql` 与 `data.sql` 完成建表与初始化数据。

### 方式二：本地开发启动

#### 1. 初始化数据库

**表结构**：开发环境启动应用时会**自动创建缺失的数据表**，无需手工建表。

**数据导入**：项目内置**演示数据**（选课记录、成绩、日志等），导入后各页面立即有内容可展示：

```bash
# 一键初始化（基础数据 + 演示数据）
mysql -uroot -p < scripts/init-db.sql

# 或分步执行
mysql -uroot -p < backend/src/main/resources/db/data.sql
mysql -uroot -p < backend/src/main/resources/db/demo-data.sql
mysql -uroot -p < scripts/seed-extra-demo.sql
```

> 演示数据规模：20 名学生、8 名教师、5 个学期、38 门课程、53 条排课、344 条选课记录、
> 298 条成绩记录、159 条课程评价。其中 `seed-extra-demo.sql` 为**当前学期**补齐成绩与教学评价
> （评价页面默认只筛当前学期，缺了这批数据会显示为空），脚本幂等、可重复执行。
> 全部选课组合已通过时间冲突校验。详见 [演示数据说明](./docs/演示数据说明.md)。
>
> 手工建表（可选）：如需手动创建表结构，执行 `backend/src/main/resources/db/schema.sql`。
> 注意该脚本含 `DROP TABLE`，会清空已有数据。

#### 2. 启动 Redis

```bash
# 无密码（默认开发配置）
redis-server

# 若设置了密码，请同步修改 application-dev.yml 中的 spring.data.redis.password
# 或复制 backend/config/application-local.example.yml 为
# backend/src/main/resources/application-local.yml，在本机文件中覆盖（不入库）
```

#### 3. 启动后端

修改 `backend/src/main/resources/application-dev.yml` 中的数据库账号密码
（默认激活 `dev,local`，也可在本机 `application-local.yml` 中覆盖，避免污染公共配置），然后：

```bash
cd backend
mvn clean compile
mvn spring-boot:run
```

后端启动成功后，控制台会打印访问地址与接口文档地址。

#### 4. 启动前端

```bash
cd frontend
npm install
npm run dev
```

前端默认运行在 http://localhost:5174 ，已配置 `/api` 代理到 `http://localhost:8080`。

#### 5. 打包部署

```bash
# 后端打包（产物：backend/target/college-elective-system.jar）
cd backend && mvn clean package -DskipTests

# 前端打包（产物：frontend/dist）
cd frontend && npm run build
```

---

## 目录结构

```
CollegeElectiveSystem/
├── backend/                                 # 后端服务
│   ├── Dockerfile
│   ├── pom.xml
│   └── src/
│       ├── main/
│       │   ├── java/com/college/elective/
│       │   │   ├── CollegeElectiveApplication.java   # 启动类
│       │   │   ├── aspect/            # 操作日志切面与注解
│       │   │   ├── common/            # 统一响应、异常、常量、Redis Key
│       │   │   ├── config/            # 安全/Redis/MyBatis-Plus/异步/文档配置
│       │   │   ├── controller/        # REST 接口
│       │   │   ├── dto/               # 请求参数对象
│       │   │   ├── entity/            # 数据库实体
│       │   │   ├── interceptor/       # 请求耗时拦截器
│       │   │   ├── lottery/           # 志愿抽签算法（纯内存、可复现）
│       │   │   ├── mapper/            # MyBatis-Plus Mapper
│       │   │   ├── security/          # JWT 与安全上下文
│       │   │   ├── service/           # 业务接口与实现
│       │   │   └── vo/                # 响应视图对象
│       │   └── resources/
│       │       ├── application*.yml   # 多环境配置
│       │       ├── logback-spring.xml # 日志配置
│       │       ├── db/                # schema.sql / data.sql
│       │       ├── lua/               # 登录失败计数 / 安全释放锁脚本
│       │       └── mapper/            # MyBatis XML
│       └── test/java/                 # 单元测试
├── frontend/                                # 前端工程
│   ├── Dockerfile
│   ├── nginx.conf
│   ├── vite.config.js
│   └── src/
│       ├── api/            # 接口封装（按模块拆分）
│       ├── layout/         # 主布局、侧边栏、顶栏
│       ├── router/         # 路由表与权限守卫
│       ├── store/          # Pinia 状态（user / app）
│       ├── styles/         # 全局样式与主题变量
│       ├── utils/          # 请求封装、字典、令牌存储
│       └── views/          # 页面（login / dashboard / student / teacher / admin / common）
│           ├── student/lottery/   # 志愿填报、抽签结果
│           └── admin/lottery.vue  # 抽签控制台
├── miniprogram/                             # 学生端微信小程序（原生，无构建依赖）
│   ├── README.md                           # 运行说明
│   ├── app.js / app.json / app.wxss        # 入口、页面注册、全局样式
│   ├── config/index.js                     # baseUrl 等配置（部署前必改）
│   ├── styles/                             # 骨架屏样式（全局 @import）
│   ├── utils/                              # request 封装、dict 字典、分享、订阅消息
│   ├── api/                                # auth / common / review / student / wx
│   └── pages/                              # login、review(5页)、timetable、grade、notice、mine
├── docs/                                    # 项目文档
├── docker-compose.yml
├── README.md
└── README.en.md
```

---

## 学生端小程序

`miniprogram/` 是面向**学生**的原生微信小程序，复用后端既有接口，无需额外部署服务。

| 页面 | 功能 |
| --- | --- |
| 待评价课程（首页） | 卡片列表、已评计数、学期筛选 |
| 填写评价 | 四维星级（支持半星）、快捷标签、匿名开关、二次确认 |
| 我的评价 | 已提交评价的查看与修改（提交后不可撤回） |
| 课程评价 | 汇总平均分、四维得分条、匿名明细（触底加载） |
| 评价趋势 | 各维度得分雷达图 + 学期折线（Canvas 手绘，无第三方依赖） |
| 公共信息 | 公告列表（未读红点、「仅看未读」、「全部标为已读」），点击展开正文 |
| 我的课表 | 按星期分组，含节次时间、周次与地点 |
| 我的成绩 | 总学分 / 已获学分 / 平均分 / 平均绩点 + 明细 |
| 个人中心 | 用户信息、功能入口、退出登录 |

**运行方式**：用微信开发者工具导入 `miniprogram` 目录即可，
AppID 选「测试号」，并在本地设置中勾选「不校验合法域名」。
接口地址在 `miniprogram/config/index.js` 中配置。

> 完整说明见 [小程序 README](./miniprogram/README.md)。
> 微信一键登录、订阅消息等需后端支持的能力见
> [功能实现说明文档 4.7.1 节](./docs/功能实现说明.md#471-小程序增强能力已实现)。

---

## 数据库设计

共 **22 张表**，完整 DDL 见 `backend/src/main/resources/db/schema.sql`。

| 表名 | 说明 | 关键约束 |
| --- | --- | --- |
| `sys_user` | 系统用户（统一身份认证） | `username` 唯一；`role` 区分角色 |
| `department` | 院系 | `dept_code` 唯一 |
| `major` | 专业 | `major_code` 唯一 |
| `student` | 学生扩展信息 | `stu_no` 唯一；`user_id` 唯一 |
| `teacher` | 教师扩展信息 | `teacher_no` 唯一；`user_id` 唯一 |
| `semester` | 学期与填报窗口 | `semester_code` 唯一；`is_current` 标记当前学期；`lottery_phase` 驱动抽签阶段 |
| `classroom` | 教室 | `room_no` 唯一 |
| `course` | 课程与开课信息 | `(course_code, semester_id)` 唯一；`version` 乐观锁 |
| `course_schedule` | 课程排课（一课程多时段） | 索引 `(semester_id, day_of_week)` |
| `course_selection` | 选课记录（抽签/调剂/代选结果） | `(student_id, course_id, semester_id)` 唯一；`lottery_round` / `drop_locked` 标记抽签来源与禁退 |
| `course_wish` | 抽签志愿（每轮草稿） | `(student_id, course_id, semester_id, round_no)` 唯一；物理删除避免唯一键残留 |
| `lottery_batch` | 抽签批次（seed、统计、状态与公布信息） | `(semester_id, round_no, attempt_no)` 唯一；重跑/回滚只改状态，历史留档 |
| `lottery_batch_snapshot` | 抽签输入快照（课程/学生/志愿） | 一批次一份，gzip + SHA-256，支持独立复算 |
| `lottery_result` | 逐志愿中签/未中原因 | 索引 `(batch_id, student_id)`、`(batch_id, course_id)`；明细按保留期清理 |
| `course_grade` | 课程成绩 | `selection_id` 唯一；`status` 控制发布状态 |
| `notice` | 系统公告 | `(status, publish_time)` 索引 |
| `sys_log` | 操作日志 | 无逻辑删除，按时间归档 |
| `course_review` | 课程评价（教学评价模块） | `selection_id` 唯一（一选课一评价）；**全库唯一不含 `deleted` 字段的业务表** |
| `user_wx_bind` | 微信身份绑定（小程序） | `(wx_appid, open_id)` 唯一；`user_id` 唯一 |
| `message_subscribe` | 订阅消息剩余次数（小程序） | `(user_id, scene)` 唯一 |
| `message_notice` | 站内信（点对点通知） | 索引 `(receiver_id, read_flag)` 支撑未读数统计 |

### 关键字段说明

- **逻辑删除**：除 `sys_log` 与 `course_review` 外，所有表使用 `deleted` 字段（0 未删除 / 1 已删除），由 MyBatis-Plus 自动处理。
  `sys_log` 按时间物理归档；`course_review` 因 `selection_id` 唯一键必须物理删除（详见 [数据库设计 3.14](./docs/数据库设计.md#314-course_review-课程评价)）。
- **乐观锁**：`course.version` 用于并发更新课程信息时的冲突检测。
- **选课唯一约束**：`course_selection` 上的唯一索引是防重复选课的最后一道数据库级保障；抽签重跑通过「有则更新、无则新增」复用同一行，避免逻辑删除行继续占用唯一键。
- **抽签阶段**：`semester.lottery_phase`（IDLE → R1_* → R2_* → CLOSED）决定学生能做什么；`selection_mode` 在本分支恒为 `LOTTERY`，仅保留字段以兼容旧库。
- **抽签可复算**：`lottery_batch.seed` 在公布时对学生可见，`lottery_batch_snapshot` 冻结当次课程池、剩余名额、排课、学生已占用时段/学分与全部志愿（SHA-256 校验），可独立复算；`lottery_result` 记录每个志愿的中签状态、未中原因与投档顺位。
- **成绩计算**：`total_score = usual_score × 0.3 + exam_score × 0.7`，绩点采用 4.0 制换算。

---

## 接口文档

系统集成 **Knife4j**，以 `dev` 环境启动后端后访问：

- Knife4j 增强文档：http://localhost:8080/api/doc.html
- OpenAPI 原始文档：http://localhost:8080/api/v3/api-docs

> 在文档页面右上角「Authorize」处填入登录接口返回的 `token`，即可直接调试需鉴权的接口。

> ⚠️ `prod` 环境已通过 `springdoc.api-docs.enabled=false` 关闭接口文档，
> 上述两个地址在生产**不可用**（改用 `GET /api/health` 做健康检查）。

### 接口分组

| 编号 | 分组 | 路径前缀 | 权限 |
| --- | --- | --- | --- |
| 01 | 认证与个人中心 | `/auth/**` | 公开 / 登录用户 |
| 02 | 学生选课 | `/student/**` | 学生 |
| 03 | 学生成绩 | `/student/grades/**` | 学生 |
| 04 | 教师工作台 | `/teacher/**` | 教师 |
| 05 | 课程管理 | `/admin/courses/**` | 管理员 |
| 06 | 学生管理 | `/admin/students/**` | 管理员 |
| 07 | 教师管理 | `/admin/teachers/**` | 管理员 |
| 08 | 基础信息 | `/admin/departments`、`/admin/majors`、`/admin/classrooms` | 管理员 |
| 09 | 学期管理 | `/admin/semesters/**` | 管理员 |
| 10 | 公告管理 | `/admin/notices/**` | 管理员 |
| 11 | 系统管理 | `/admin/system/**` | 管理员 |
| 12 | 公共接口 | `/common/**` | 登录用户 |
| 13 | 学生教学评价 | `/student/reviews/**`、`/student/courses/{id}/review-summary` | 学生 |
| 14 | 教师教学评价 | `/teacher/reviews/**`、`/teacher/courses/{id}/reviews` | 教师 |
| 15 | 评价管理 | `/admin/reviews/**` | 管理员 |
| 16 | 学生志愿抽签 | `/student/lottery/**` | 学生 |
| 17 | 抽签管理 | `/admin/lottery/**`、`/admin/semesters/{id}/lottery/**` | 管理员 |

### 统一响应结构

```json
{
  "code": 200,
  "message": "操作成功",
  "data": {},
  "timestamp": "2026-09-11 10:30:00",
  "success": true
}
```

| 状态码 | 含义 |
| --- | --- |
| 200 | 成功 |
| 400 | 参数校验失败 |
| 401 | 未登录或登录已过期 |
| 403 | 无操作权限 |
| 2001-2009 | 用户与权限相关业务错误 |
| 3001-3019 | 课程、选课与志愿抽签相关业务错误（3013 禁退 / 3014 阶段不允许 / 3015 志愿不存在 / 3016 超限 / 3017 批次不存在 / 3018 学期已归档 / 3019 课程已修完） |
| 4001-4004 | 成绩相关业务错误 |
| 5001-5005 | 系统与数据相关业务错误（5005 当前学期未设置） |
| 6001-6006 | 教学评价相关业务错误（6006 当前不在评价开放时间内） |
| 7001-7006 | 微信小程序相关业务错误 |

---

## 选课机制（志愿 + 抽签）

系统的选课机制：**填报期内提交志愿，截止后统一抽签**。
名额在抽签时一次性写定，运行期只有退选与代选两类变更，均即时体现。

> 抽签结果写入 `course_selection`，课表、成绩、教师名单、导出等下游模块无需感知差异。

### 1. 一次完整的选课周期

```
① 管理员开启 R1 填报（lottery_phase = R1_COLLECTING）
        ↓
② 学生在填报期提交志愿（整批覆盖，幂等 upsert，无锁无竞争）
        ↓
③ 管理员截止填报（R1_LOCKED）
        ↓
④ 管理员执行抽签（R1_DRAWING）：读数据库快照 → 内存批算 → 事务内落库
        ↓
⑤ 公布结果（R1_PUBLISHED）：开放 R1 退选窗口
        ↓
⑥ R2：仅剩余名额的课程可再填一轮，R2_PUBLISHED 为最终结果（禁退）
```

### 2. 时间冲突判定规则

两条排课记录被判定为冲突，需同时满足：

1. **同一天**：`day_of_week` 相同；
2. **节次重叠**：`startA ≤ endB && endA ≥ startB`；
3. **周次重叠**：`[startWeekA, endWeekA]` 与 `[startWeekB, endWeekB]` 有交集；
4. **周类型兼容**：若一方为「每周」则冲突；若为「单周 / 双周」则需存在同为奇偶数的公共周次。

判定实现在 `ScheduleConflictUtils`，被「提交前复核（`/student/lottery/precheck`）」
与「教务代选」共用；抽签批算内部使用同一套规则做硬约束。

### 3. 名额口径

余量统一按数据库口径计算：

```sql
remaining = max_capacity - selected_count      -- 不小于 0
```

`selected_count` 由抽签落库、退选、教务代选在事务内同步维护；
抽签公布后会按 `course_selection` 真实记录数重算一次，管理员也可随时触发
`POST /admin/courses/selection/sync`。

> 余量只保留数据库一份，避免出现「缓存与库两份数字」的口径漂移。

### 4. 退选

- 学生退选复用 `POST /student/courses/{courseId}/drop`；
- R1 公布后可退，超过 `r1_drop_deadline` 关闭；R2 结果 `drop_locked = 1`，退选返回 `3013`；
- 已发布成绩的课程不可退（草稿成绩不锁定退课）；教务代退选不受窗口限制（补救场景）。

### 5. Redis 仍在用在哪里

| Redis Key | 类型 | 说明 |
| --- | --- | --- |
| `elective:selection:switch` | String | 填报通道总开关（on / off），关闭后提交志愿返回 `3007` |
| `elective:auth:token:{userId}` | String | 令牌白名单 |
| `elective:lottery:draw:lock:{semesterId}:{round}` | String | 抽签单写者锁（10 分钟） |
| `elective:lottery:hot:{semesterId}:{round}` | String(JSON) | 填报热度快照（2 小时） |

> 课程余量与已选集合不占用 Redis。

### 6. 志愿 + 抽签（LOTTERY 模式）

#### 6.1 阶段状态机

```
IDLE
 └─ 开启 R1 → R1_COLLECTING ─ 截止 → R1_LOCKED ─ 抽签 → R1_DRAWING ─ 公布 → R1_PUBLISHED
                                                                          │（退选窗口）
                                                                          └─ 开启 R2 → R2_COLLECTING
                                                                                        └─ … → R2_PUBLISHED（最终）
```

- 执行方式默认「自动」：填报截止后，下一次打开页面即自动完成「截止 → 抽签 → 公布」；
  管理员可随时切「手动」，逐步点击核对停开课程与数据；
- R1 公布后开放退选窗口（`r1_drop_deadline`），开启 R2 时自动关闭；
- R2 结果为最终结果，`course_selection.drop_locked = 1`，退选返回 `3013`。

#### 6.2 名额口径为什么用数据库

分配期的名额口径是 `course.max_capacity - COUNT(course_selection.status=1)`（数据库快照）。
名额在内存批算时扣减、落库后不再对外释放，因此不存在「同一名额被两次分配」的可能。

#### 6.3 投档规则

1. **学生维度投档**：按权重（`MIXED` = 点数 → 已获学分 → `HMAC-SHA256(seed, studentId)`）排序，
   一名学生只被处理一次，避免「课程维度轮转」造成的无解死锁；
2. **志愿序只在本生内部生效**：第 1 志愿优先于第 2 志愿；一人可中多门，不 break；
3. **硬约束**：不撞课（与已选/已中签课程）、不超学分、不重复占用、已选中课程不再投、停开课程记 `COURSE_CANCELLED`；
4. **软约束**：志愿之间撞课只提示、不阻断——否则会扼杀「A 不中落 B」；
5. **调剂**：仅对零中签且接受调剂的学生，按同类课程 / 同院系（或公选）静态调剂，且仍受撞课与学分约束；
6. **不超发**：名额在内存中扣减，落库前不再对外释放。

#### 6.4 落库与重跑

- 结果明细 `lottery_result` 按 500 条批量插入；
- 中签记录写入 `course_selection` 时采用「有则复用、无则新增」，规避逻辑删除行占用唯一键；
- 重跑前先把本轮 `select_type in (3,4)` 置回「已退选」，并把旧批次置为 `SUPERSEDED`
  （批次与明细保留留档），因此**重跑幂等**且历史可追溯；
- 抽签使用 Redis 单写者锁（`elective:lottery:draw:lock:{semesterId}:{round}`），失败自动回退到 `*_LOCKED`。

#### 6.5 公平性与可验证

- 提交时间**不参与**权重，填报期内任何时刻提交等价；
- 公布时公开 `lottery_batch.seed`，配合志愿快照即可被第三方独立复算；
- 逐志愿留下「中签 / 未中原因 / 投档顺位」，避免黑箱；
- 热度只给原始人数与分档，不给排名/中签率/百分比概率，聚合公告走 2 小时快照，压制羊群效应。

#### 6.6 关键配置

```yaml
elective:
  lottery:
    enabled: true                 # 总开关（紧急回退用）
    weight-strategy: MIXED        # RANDOM / POINTS / MIXED
    force-adjust: true            # 强制接受调剂
    max-wishes: 8                 # 每轮最多志愿数
    points-budget: 100            # 每轮点数总额度
    min-open-wish-count: 0        # 最低开课志愿数（生产建议 15）
    hot-cache-seconds: 7200       # 热度快照缓存
    hot-threshold-medium: 1.0
    hot-threshold-high: 2.0
    hot-threshold-extreme: 4.0
    draw-lock-seconds: 600        # 抽签单写者锁
```

> 详细实现见 [架构设计 5.7](./docs/架构设计.md)、[功能实现说明 2.7](./docs/功能实现说明.md#27-志愿--抽签模块lottery)、
> [接口文档 20](./docs/接口文档.md#20-志愿填报与抽签)。

---

## 账号说明

初始化脚本 `data.sql` 已内置演示数据，**所有账号初始密码均为 `123456`**。

| 角色 | 账号 | 密码 | 说明 |
| --- | --- | --- | --- |
| 管理员 | `admin` | `123456` | 系统管理员 |
| 教师 | `T2026001` | `123456` | 张明远 · 教授（计算机学院） |
| 教师 | `T2026002` | `123456` | 李承阳 · 副教授（电信学院） |
| 教师 | `T2026003` | `123456` | 王雅琴 · 教授（经管学院） |
| 教师 | `T2026004` | `123456` | 陈静怡 · 讲师（外语学院） |
| 教师 | `T2026005` | `123456` | 赵一鸣 · 副教授（艺术学院） |
| 学生 | `2026010101` | `123456` | 刘思远 · 计科2601 |
| 学生 | `2026010102` | `123456` | 孙嘉怡 · 计科2601 |
| 学生 | `2026010201` | `123456` | 周子昂 · 软工2601 |
| 学生 | `2026020101` | `123456` | 吴雨桐 · 电信2601 |
| 学生 | `2026030101` | `123456` | 郑宇轩 · 工商2601 |

> 初始化数据中的密码使用 `{noop}` 前缀表示明文，便于快速体验；
> 通过管理端新建用户或修改密码时，系统会自动使用 **bcrypt** 加密存储。
> **生产环境请务必修改所有默认密码，并通过环境变量覆盖 `JWT_SECRET`。**

---

## 常见问题

<details>
<summary><b>1. 提交志愿提示「选课通道已关闭」？</b></summary>

检查三处配置：
- `elective.selection.enabled` 是否为 `true`（`application.yml`）；
- Redis 中 `elective:selection:switch` 是否为 `off`（管理员可在系统管理中切换）；
- 当前学期是否处于填报阶段（`lottery_phase = R1_COLLECTING / R2_COLLECTING`）且在
  `wish_start_time ~ wish_end_time` 窗口内。
</details>

<details>
<summary><b>2. 学生端怎么选课？为什么没有「选课」按钮？</b></summary>

本系统的选课入口是「志愿填报」，提交后由抽签统一分配名额，因此没有逐个点选的按钮。
若页面提示「当前学期暂未开放志愿填报」，说明该学期的 `lottery_phase` 还不是
`R1_COLLECTING`/`R2_COLLECTING`，请管理员在「抽签管理」中开启对应轮次。
</details>

<details>
<summary><b>3. 数据库已选人数与页面显示不一致？</b></summary>

余量完全以数据库 `course.selected_count` 为准，不经过 Redis。
若数字异常（例如手工改过库），调用 `POST /admin/courses/selection/sync` 立即重算即可。
</details>

<details>
<summary><b>4. 登录后刷新页面被踢回登录页？</b></summary>

令牌默认有效期为 2 小时（`elective.jwt.expire-seconds`），
且令牌以「白名单」形式存于 Redis。若 Redis 被清空或后端重启导致 Redis 数据丢失，令牌将失效。
另需确认前后端时间同步，避免 JWT 校验因时间偏差失败。
</details>

<details>
<summary><b>5. 前端开发环境接口 404？</b></summary>

确认 `frontend/.env.development` 中 `VITE_PROXY_TARGET` 指向的后端地址与端口正确，
且后端 `server.servlet.context-path` 为 `/api`（前端请求前缀已包含 `/api`）。
</details>

<details>
<summary><b>6. Maven 编译报 Lombok 相关「找不到符号」？</b></summary>

确认 `pom.xml` 的 `maven-compiler-plugin` 中已配置 `annotationProcessorPaths` 引入 Lombok，
且 IDE 已启用注解处理（IDEA：Settings → Build → Compiler → Annotation Processors）。
</details>

---

## 开发规范

### 代码规范

- **分层清晰**：Controller 只做参数校验与响应组装，业务逻辑集中在 Service。
- **对象隔离**：入参使用 `DTO`，出参使用 `VO`，避免直接暴露实体。
- **异常统一**：业务异常抛出 `BusinessException`，由全局处理器转换为统一响应。
- **常量集中**：业务枚举与状态值统一维护在 `Constants`，Redis Key 统一维护在 `RedisKeys`。
- **事务边界**：写操作标注 `@Transactional(rollbackFor = Exception.class)`。
- **日志规范**：关键业务节点打印 INFO，异常打印 ERROR 并携带上下文参数。

### 命名规范

| 类型 | 规范 | 示例 |
| --- | --- | --- |
| 类 | 大驼峰 | `CourseSelectionService` |
| 方法 / 变量 | 小驼峰 | `selectCourse` |
| 常量 | 大写下划线 | `COURSE_STATUS_NORMAL` |
| 数据库表 / 字段 | 小写下划线 | `course_selection.student_id` |
| 前端组件 | 小写中划线 | `course-card.vue` |
| 前端变量 | 小驼峰 | `courseList` |

### 分支与提交

```
main / master     生产分支，保持可发布状态
develop           开发主干
feature/xxx       功能分支
hotfix/xxx        紧急修复分支
```

提交信息建议遵循 Conventional Commits：

```
feat: 新增志愿填报前的时间冲突复核
fix: 修复抽签公布后已选人数未同步问题
docs: 完善 README 部署说明
refactor: 重构成绩计算逻辑
test: 补充排课冲突算法单元测试
```

---

## 参与贡献

1. Fork 本仓库
2. 新建 `Feat_xxx` 分支
3. 提交代码
4. 新建 Pull Request

---

## 许可证

本项目基于 [MIT + No Capture License (MITNC-1.1)](./LICENSE) 分发：对普通使用者等同 MIT 宽松条款，但第 2 条排除实施「不对称研究限制 / VIP 门控」的 AI 实验室（Excluded Party）。

## 相关文档

- [环境安装指南](./docs/环境安装指南.md) —— MySQL 与 Redis 安装配置
- [演示数据说明](./docs/演示数据说明.md) —— 内置演示数据与页面效果
- [**功能实现说明**](./docs/功能实现说明.md) —— 选课与成绩模块的业务规则，教学评价模块实现说明
- [小程序说明](./miniprogram/README.md) —— 学生端微信小程序的运行与配置
- [架构设计](./docs/架构设计.md)
- [数据库设计](./docs/数据库设计.md)
- [接口文档](./docs/接口文档.md)
- [部署运维](./docs/部署运维.md)
- [开发指南](./docs/开发指南.md)
- [文档索引](./docs/文档索引.md)
- [English README](./README.en.md)
