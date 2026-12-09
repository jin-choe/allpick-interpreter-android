# Allpick Interpreter — Phase 2 AI Online Proxy (Cloudflare Worker)

프리미엄 AI 온라인(월 ₩9,900)용 초고속 양방향 자동 언어감지·통역 중계 서버입니다.
API 키는 절대 Android APK 안에 넣지 않고, 이 Cloudflare Worker 시크릿에만 보관합니다.

## 배포 방법 (1회)
```powershell
cd cloudflare-worker
npx wrangler login
npx wrangler secret put GEMINI_API_KEY
# (선택: 자연스러운 AI 목소리 원할 때만)
npx wrangler secret put OPENAI_API_KEY
npx wrangler deploy
```

배포된 URL(`https://allpick-interpreter-api.<subdomain>.workers.dev/api/interpret`)을 GitHub Repository Secrets의 `AI_PROXY_URL`에 등록하면 이후 빌드되는 APK/AAB에 자동 반영됩니다.
