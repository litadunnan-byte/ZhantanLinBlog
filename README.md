# 余白 · 博客与笔记

一个以本地 Markdown 为内容源的个人博客与笔记系统，Java 前后端分离。公开端只展示 `visibility: public` 的内容。代码与文档进 Git，**文章与笔记不进 Git**。

## 技术栈

| 部分 | 选型 |
| --- | --- |
| 后端 | Spring Boot 3.3 + Java 17 + Maven |
| 前端 | Vue 3 + TypeScript + Vite |
| 内容 | 本地 Markdown + YAML Front Matter |
| 索引 | 当前为文件扫描；后续接入 MySQL 8.4 |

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
