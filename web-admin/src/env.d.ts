/// <reference types="vite/client" />

declare const __BACKEND_URL__: string;
declare const __BACKEND_KEY__: string;

interface ImportMetaEnv {
  readonly VITE_AMPLIFY_BACKEND_URL?: string;
  readonly VITE_AMPLIFY_PUBLISHABLE_KEY?: string;
}

interface ImportMeta {
  readonly env: ImportMetaEnv;
}
