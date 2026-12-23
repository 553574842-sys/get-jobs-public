import type { NextConfig } from "next";

// 读取服务器配置
const serverConfig = require('./server.config.js');

const nextConfig: NextConfig = {
  basePath: process.env.NEXT_PUBLIC_GETJOBS_BASE_PATH ?? '',
  ...(process.env.GETJOBS_WEB_EXPORT_DIRECTORY ? { distDir: process.env.GETJOBS_WEB_EXPORT_DIRECTORY } : {}),
  // 将API配置暴露给客户端
  env: {
    API_BASE_URL: process.env.NEXT_PUBLIC_API_BASE ?? serverConfig.api.baseUrl,
    APP_NAME: serverConfig.app.name,
    APP_VERSION: serverConfig.app.version,
  },

  // 静态导出配置
  output: 'export',
  // 禁用图片优化（静态导出不支持）
  images: {
    unoptimized: true,
  },
};

export default nextConfig;
