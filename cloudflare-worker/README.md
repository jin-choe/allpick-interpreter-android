# Allpick Interpreter — Cloudflare Worker Proxy v3.1 (OpenAI `gpt-6-luna`, 추론 OFF)

앱에 OpenAI API 키를 내장하지 않고 안전하게 실시간 번역을 중계하며, **비용 폭탄·어뷰징 추적·즉시 차단**을 0원으로 방어하는 Cloudflare Worker입니다.

## 주요 기능 (v3.1)
- **OpenAI `gpt-6-luna` 기본 탑재 (`reasoning_effort: "none"` 추론 OFF 고정)** (장애 시 `gpt-5.4-nano` 자동 폴백, 입력 $0.10 / 출력 $0.50 per 1M tokens)
- **24시간 Edge 캐싱**: 자주 쓰는 여행 회화 재번역 시 API 원가 **₩0** (`X-Allpick-Cache: HIT`)
- **이중 Rate Limit**:
  - `(IP + DeviceId)`: 분당 10회 / 시간당 60회
  - `IP 단독` (앱 삭제 후 재설치 우회 방어): 시간당 80회
  - 글로벌 서킷브레이커: 시간당 400회
- **유출·어뷰징 유저 추적 (₩0)**:
  - Cloudflare `관찰 가능성(Observability)` 구조화 로그에 IP·국가·`deviceId`·티어·토큰·예상 원화 비용 자동 기록 *(사생활 보호를 위해 원문·번역문 텍스트는 절대 기록하지 않음)*
  - `GET /api/admin/stats` (`X-Admin-Token` 헤더 인증)로 상위 호출 유저(IP/기기ID/예상 비용) 즉시 조회
- **코드 수정 없는 즉시 차단 (Cloudflare 환경변수)**:
  - `BLOCKED_IPS`: 쉼표 구분 IP 차단 (예: `1.2.3.4,5.6.7.8`)
  - `BLOCKED_DEVICES`: 쉼표 구분 기기ID 차단
  - `EMERGENCY_SHUTDOWN`: `true` 설정 시 전체 API 호출 즉시 동결(`503`)
  - `OPENAI_MODEL`: 기본 `gpt-6-luna` 변경 가능

## 시크릿 (Cloudflare Dashboard → 설정 → 변수 및 비밀)
- `OPENAI_API_KEY` (필수, 비밀)
- `ADMIN_TOKEN` (선택, 비밀 — `/api/admin/stats` 조회용)
- `APP_SHARED_SECRET` (선택, 비밀)
