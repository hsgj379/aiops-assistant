# =====================================================================
# AIOps 前端镜像（多阶段构建）
#   构建阶段：Node 20 安装依赖并执行 vue-tsc + vite build
#   运行阶段：Nginx 托管静态产物，并把 /api 反代到后端容器
# 构建上下文为 aiops-web 目录：
#   docker build -t aiops-web:local aiops-web
# =====================================================================

# ---------- 构建阶段 ----------
FROM node:20-alpine AS build
WORKDIR /app

# 国内网络可用 --build-arg NPM_REGISTRY=https://registry.npmmirror.com 切换镜像站
ARG NPM_REGISTRY=https://registry.npmjs.org
COPY package.json package-lock.json ./
RUN npm ci --registry=${NPM_REGISTRY} --no-audit --no-fund

COPY tsconfig.json tsconfig.node.json vite.config.ts index.html ./
COPY src ./src

# package.json 里的 build = vue-tsc --noEmit && vite build，类型错误会直接让镜像构建失败
RUN npm run build

# ---------- 运行阶段 ----------
FROM nginx:1.27-alpine

RUN apk add --no-cache tzdata
ENV TZ=Asia/Shanghai

COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist /usr/share/nginx/html

EXPOSE 80

HEALTHCHECK --interval=30s --timeout=5s --start-period=10s --retries=3 \
    CMD wget -q -O- http://127.0.0.1/ >/dev/null || exit 1
