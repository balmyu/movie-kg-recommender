# Vue 3 前端

## 开发模式

先在项目根目录启动 Spring Boot：

```powershell
mvn spring-boot:run
```

再打开一个 PowerShell：

```powershell
cd frontend
npm install
npm run dev
```

浏览器访问 `http://127.0.0.1:5173`。Vite 会将 `/search` 等请求代理到 `http://127.0.0.1:8080`。

## 构建

只生成前端产物：

```powershell
npm run build
```

将前端构建到 Spring Boot 的静态资源目录：

```powershell
npm run build:spring
```

执行 `build:spring` 后重新启动 Spring Boot，即可直接访问 `http://localhost:8080`。
