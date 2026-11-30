# Stock Research

React/TypeScript frontend + Spring Boot backend stock analysis app.

## Testing

```bash
# Backend unit + integration tests (H2)
./gradlew test

# Frontend unit tests (vitest)
cd frontend && npm test

# End-to-end tests (Playwright) — requires dev stack running:
#   backend  http://localhost:8080  (bootJar / bootRun)
#   frontend http://localhost:5173  (npm run dev)
cd frontend && npm run test:e2e

# Everything
cd frontend && npm run test:all
```

E2E suite: `frontend/e2e/app.spec.ts` — all tabs, invalid-input handling, and a
real CUSTOM/NVDA validation job lifecycle (QUEUED→RUNNING→COMPLETE→result).
First run: `npx playwright install chromium`.
