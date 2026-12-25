import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

export default defineConfig(() => {
  const raw = (process.env.CLOUDFLARE_BACKEND_URL || process.env.VITE_CLOUDFLARE_BACKEND_URL || '').trim();
  let url: URL;
  try { url = new URL(raw); } catch {
    throw new Error('Set CLOUDFLARE_BACKEND_URL to the deployed Worker HTTPS origin.');
  }
  if (url.protocol !== 'https:' || url.username || url.password || url.pathname !== '/' || url.search || url.hash ||
      /\.(amplifyapp\.com|supabase\.co)$/i.test(url.hostname)) {
    throw new Error('CLOUDFLARE_BACKEND_URL must be a Worker HTTPS origin, with no path, credentials or query.');
  }
  return {
    plugins: [react()],
    define: { __CLOUDFLARE_BACKEND_URL__: JSON.stringify(url.origin) },
  };
});
