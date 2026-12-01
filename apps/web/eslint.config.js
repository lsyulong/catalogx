import js from '@eslint/js';
import tseslint from 'typescript-eslint';

export default tseslint.config(js.configs.recommended, ...tseslint.configs.recommended, {
  files: ['src/**/*.{ts,tsx}'],
  languageOptions: {
    globals: {
      window: 'readonly',
      document: 'readonly',
      sessionStorage: 'readonly',
      fetch: 'readonly',
      URL: 'readonly',
      Headers: 'readonly',
      RequestInit: 'readonly',
      AbortSignal: 'readonly',
    },
  },
});
