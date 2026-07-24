import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

// The backend serves the repository API on :8080. Proxying keeps the frontend
// origin-relative so no base URL has to be configured for local development.
export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: {
      "/api": {
        target: process.env.BACKEND_URL ?? "http://localhost:8080",
        changeOrigin: true,
      },
    },
  },
});
