import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

export default defineConfig({
  plugins: [react()],
  // Amplify sets these during each deployment. Both are safe to ship to browsers.
  define: {
    __BACKEND_URL__: JSON.stringify(process.env.AMPLIFY_BACKEND_URL || process.env.VITE_AMPLIFY_BACKEND_URL || ''),
    __BACKEND_KEY__: JSON.stringify(
      process.env.AMPLIFY_BACKEND_PUBLISHABLE_KEY || process.env.VITE_AMPLIFY_PUBLISHABLE_KEY || ''
    ),
  },
});
