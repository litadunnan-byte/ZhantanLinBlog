# 余白 · 博客与笔记

一个以本地 Markdown 为内容源的个人博客与笔记系统，Java 前后端分离。公开端只展示 `visibility: public` 的内容。代码与文档进 Git，**文章与笔记不进 Git**。

## 技术栈

| 部分 | 选型 |
| --- | --- |
| 后端 | Spring Boot 3.3 + Java 17 + Maven |
| 前端 | Vue 3 + TypeScript + Vite |
| 内容 | 本地 Markdown + YAML Front Matter |
| 索引 | 文章仍按文件扫描，mysql 配置启用 MySQL 8.4 与 Flyway 迁移 |

## 目录

```text
Blog/
├─ content/        Markdown 正文与笔记，只在本地维护
├─ media/          图片与附件，不进 Git
├─ server/         Spring Boot 后端
├─ web/            Vue 前端
└─ docs/           需求文档与决策记录
```

仓库不包含任何文章或笔记。新克隆项目后，先创建 `content/` 并放入自己的 Markdown（格式见下文）。

## 本地启动

需要 JDK 17 与 Node.js 18+。本机 PATH 里的 `java` 可能是 Java 8，请确认 `JAVA_HOME` 指向 JDK 17（Maven 会使用它）。

```powershell
# 终端 1：后端（工作目录必须是 server/，内容目录默认 ../content）
cd server
mvn spring-boot:run

# 终端 2：前端
cd web
npm install
npm run dev
```

打开 http://127.0.0.1:5173 。前端开发服务器会把 `/api` 代理到 `http://127.0.0.1:8080`，因此不需要额外配置 CORS。

生产构建：

```powershell
cd web
npm run build        # 产物在 web/dist
cd ../server
mvn package          # 产物在 server/target/blog-server-0.1.0.jar
```

## MySQL 8.4 本地初始化

在 `server/` 下操作。默认启动方式保持文件模式，不需要数据库。启用数据库后，现有文章仍来自 Markdown，不会自动导入笔记或生成管理员账号。

1. 首次在 MySQL 客户端执行 [create-database.sql](server/create-database.sql)，创建专用空库 `minovale_blog`。若库已存在，先确认它属于本项目。日常启动无需再执行。
2. 本机没有 `.env` 时复制 [配置模板](server/.env.example) 为 `server/.env`。填写本机账号和密码，使用 Spring properties 格式。该文件被 Git 忽略。也可以使用同名环境变量。
3. 启用 mysql 配置启动，Flyway 自动应用 [版本迁移](server/src/main/resources/db/migration)。已执行的脚本保持不变，后续变更新增版本文件。

```powershell
# 工作目录 server/
mvn spring-boot:run "-Dspring-boot.run.profiles=mysql"
```

验证数据库时执行 `mvn test "-Dblog.mysql.test=true"`。该命令会应用待执行的迁移，验证角色种子和中文、表情符号读写。验证用的标签写入自动回滚，迁移保留。普通 `mvn test` 跳过 MySQL 集成测试。

## 首次创建站长

在 `server/` 工作目录确保 MySQL 已配置。仅首次初始化时，将 `.env.admin.example` 复制为 `.env.admin`，以 UTF-8 填写用户名、昵称和登录密码。每个值占一行，等号之后的字符直接作为值，不加引号。登录密码与数据库连接密码分开设置。

```powershell
mvn spring-boot:run "-Dspring-boot.run.profiles=mysql,init-admin" "-Dspring-boot.run.arguments=--spring.main.web-application-type=none"
```

该命令只在非 Web 模式执行。已有管理员时停止，不能用来重置密码。新建成功并核验账号后会清空本机 `.env.admin` 中的密码字段。普通服务启动不读取该文件。

账号服务为首个站长分配 ADMIN，管理员可创建 AUTHOR 并指定是否送审。访客无需账号。

## 本机登录

使用 mysql 配置启动后端。仅在本机 `web/.env.local` 设置 `BLOG_LOGIN_PATH`，格式为两个分别由 32 位小写十六进制随机字符组成的路径段，每段以斜杠开头。更换后重启 Vite，发布时重新构建。未配置则关闭登录页入口。通过本机回环地址或 HTTPS 直接访问该路径，刷新和退出均保留原路径。前台无登录链接。路径仅控制页面展示，后台权限仍需服务端校验。

普通会话默认空闲 30 分钟过期。记住当前设备时，浏览器 Cookie 保留 7 天。当前会话保存在服务内存中，重启后需重新登录。后台工作区、双因素认证及完整授权尚未接入，仅供本机使用。

## 接口

```http
GET /api/posts
```

```json
{
  "items": [
    {
      "slug": "local-first-writing",
      "title": "把写作还给本地",
      "excerpt": "……",
      "date": "2026-11-18",
      "category": "数字花园",
      "tags": ["Markdown"],
      "featured": true,
      "readingTime": 2
    }
  ],
  "total": 6
}
```

只返回公开内容，响应中不含正文、来源路径和可见性字段。

## 内容格式

```markdown
---
title: 标题
slug: 可选，默认取文件名
date: 2026-11-18
category: 分类
tags: [标签一, 标签二]
visibility: public
featured: true
excerpt: 可选，缺省时取正文第一段
---

正文……
```

规则：

- `visibility` 缺失、为空或写错，一律按 `private` 处理。
- 私有内容不会出现在列表接口中；同名 slug 时公开版本优先。
- 图片与附件放在根目录 `media/`，用相对路径引用；`content/` 与 `media/` 都不进 Git。
- 当前版本每次请求重新扫描目录，改完 Markdown 刷新页面即可看到。

## 当前进度

已完成：后端骨架、Markdown/Front Matter 解析、公开文章列表接口、Vue 首页（真实数据、明暗主题、加载/错误/空状态）。

下一步：文章详情页、归档与分类页、单管理员登录、目录监听、MySQL 索引、导入流程、附件访问控制。
