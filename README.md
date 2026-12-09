# 체크인 (Check-In)

> 호텔 예약 및 양도 거래 플랫폼 — **쌍용교육센터 11기 최종 팀 프로젝트 평가 1위**  
> 개발 기간: `2025.10.13 ~ 2025.11.14` | 팀 구성: 5인 (기여도 36%, 코드라인 기준)

**체크인(Check-In)**은 숙박시설 검색부터 객실·다이닝 예약, 결제, 리뷰, 예약 양도 중고거래, 관리자 운영까지 아우르는 종합 호텔 예약 플랫폼입니다.  
Next.js 프론트엔드와 Spring Boot 기반 RESTful 백엔드로 구성되어 있습니다.

> 기존 `check-in-frontend`와 `check-in-backend` 저장소를 커밋 이력을 유지한 채 하나로 통합한 모노레포입니다.  
> 포트폴리오 프로젝트로 현재 AWS EC2 운영은 종료된 상태이며, 아래 실행 가이드를 통해 로컬 환경에서 실행할 수 있습니다.

---

## 주요 화면

| 메인 검색 & 예약 양도 | 객실 예약 및 결제 | 결제 완료 & QR 발급 |
| :---: | :---: | :---: |
| ![메인 화면](docs/images/screen-main.png) | ![결제 화면](docs/images/screen-payment.png) | ![결제 완료 QR](docs/images/screen-complete.png) |

---

## 시스템 아키텍처 & ERD

### System Architecture
![시스템 아키텍처](docs/images/architecture.png)

### ERD
![데이터베이스 ERD](docs/images/erd.png)

---

## 담당 역할 (My Role)

- **예약·중고거래 동시성 제어**: 객실/다이닝 예약 및 양도 거래 결제 과정의 중복 처리 방지를 위한 Redis 락 + DB 비관적 락 설계·구현
- **성능 최적화**: `CompletableFuture` 기반 통계 5종 병렬 조회 적용, DB 인덱스 및 동적 쿼리 최적화
- **DB 스키마 형상 관리**: Flyway 기반 마이그레이션 체계(`V1` ~ `V66`) 도입 및 팀원 간 스키마 변경 관리
- **인프라 및 CI/CD 구축**: Nginx 리버스 프록시(HTTPS·OAuth2·쿠키 연동), Docker Compose 환경 구성, GitHub Actions 빌드·배포 파이프라인 구축 및 최적화

---

## 핵심 트러블슈팅 및 기술적 의사결정

### 1. Redis 락 + DB 비관적 락 이중 적용 (예약·양도 거래 동시성 제어)
- **문제**: 인기 객실이나 예약 양도 매물에 다수 사용자가 동시에 결제를 시도할 경우, 중복 예약이나 중복 결제가 발생할 위험이 있었습니다.
- **해결**:
  - **1차 제어 (Redis)**: 결제 진입 시점([`ReservationLockService`](backend/src/main/java/com/sist/backend/service/ReservationLockService.java))에 Redis 기반 예약 잠금을 걸어 다른 사용자의 동시 진입을 빠르게 차단했습니다.
  - **2차 제어 (DB Pessimistic Lock)**: 실제 결제 확정 트랜잭션([`UsedTradeRepository#findByIdForUpdate`](backend/src/main/java/com/sist/backend/repository/UsedTradeRepository.java))에 `@Lock(LockModeType.PESSIMISTIC_WRITE)` (`SELECT ... FOR UPDATE`)를 적용해 Redis 락 만료나 네트워크 지연 상황에서도 DB 레벨 정합성을 보장했습니다.

### 2. GitHub Actions 배포 파이프라인 최적화 (**배포 시간 20분 → 2분 미만 단축**)
- **문제**: 저사양 EC2 인스턴스에서 직접 소스를 빌드할 때 메모리 부족과 약 20분에 달하는 긴 배포 시간이 발생했고, 모노레포 통합 이후 워크플로우가 하위 디렉터리에 남아 자동 실행되지 않았습니다.
- **해결**:
  - GitHub Actions 러너에서 사전 빌드(Gradle JAR / Next.js `.next`) 후 `tar.gz` 단일 아카이브로 압축 전송하는 방식으로 전환해 **배포 시간을 20분에서 2분 미만으로 단축**하고 EC2 빌드 부하를 제거했습니다.
  - 워크플로우를 루트 [`.github/workflows/`](.github/workflows)로 정비하고 **CI(자동 빌드 검증)**와 **CD(수동 배포 `workflow_dispatch`)**를 분리했으며, 기존 배포 스크립트의 과도한 권한 설정(`chmod 777`), `StrictHostKeyChecking=no`, OS 호환성 버그(`stat -f%z` → `stat -c%s`)를 개선했습니다.

### 3. 통계 조회 병렬 처리 (`CompletableFuture`)
- **문제**: 관리자 대시보드에서 5개의 독립적인 통계 쿼리를 순차 실행하면서 전체 응답 시간이 누적되었습니다.
- **해결**: `CompletableFuture`로 5개 통계 조회 작업을 병렬 실행하도록 리팩터링해 대시보드 응답 시간을 단축했습니다.

### 4. Nginx 리버스 프록시 기반 인증 및 OAuth2 연동 문제 해결
- **문제**: 프론트엔드와 백엔드가 별도 EC2에 분리 배포되어 교차 도메인 쿠키 전달이 실패하고, 소셜 로그인(Naver/Kakao OAuth2) 콜백 시 `X-Forwarded-Proto` 불일치로 리다이렉트 오류가 발생했습니다.
- **해결**: Nginx 리버스 프록시([`default.conf.template`](frontend/nginx/default.conf.template))로 `/api/`, `/oauth2/`, `/login/oauth2/` 경로를 단일 도메인 하위로 통합하고, `X-Forwarded-Proto` 헤더와 `proxy_cookie_path` / `proxy_cookie_domain off`를 설정해 쿠키 공유 및 소셜 로그인 콜백을 안정화했습니다.

### 5. Flyway 기반 팀 DB 스키마 버전 관리
- **문제**: 팀원들이 각자 로컬/운영 DB 스키마를 수동으로 수정하면서 테이블·컬럼 불일치로 인한 배포 오류가 반복되었습니다.
- **해결**: Flyway 마이그레이션([`db/migration`](backend/src/main/resources/db/migration), `V1` ~ `V66`)을 도입해 스키마 변경을 SQL 버전 파일로 코드와 함께 관리하도록 표준화했습니다.

---

## 주요 기능

### 호텔 검색 및 예약
- **검색 및 필터링**: 지역, 날짜, 인원, 가격, 카테고리, 편의시설 기반 검색
- **호텔 상세**: 이미지 갤러리, 위치(카카오 맵), 리뷰, 실시간 조회수 갱신
- **객실 및 다이닝 예약**: 날짜별 객실 예약, 레스토랑 타임슬롯 예약, Redis 기반 예약 잠금(동시 예약 방지)

### 결제 및 혜택
- **토스페이먼츠(Toss Payments)** 결제 연동 및 서버 측 결제 검증/취소
- **캐시/포인트** 적립·부분 결제, **할인 쿠폰** 적용, 구매 금액 기반 **회원 등급** 시스템

### 사용자 및 커뮤니티
- **인증/보안**: 일반 회원가입/로그인, 소셜 로그인(Naver, Kakao OAuth2), JWT(Access/Refresh Token), BCrypt 비밀번호 암호화
- **마이페이지**: 예약 내역, 리뷰, 1:1 문의, 즐겨찾기, 최근 본 호텔 관리
- **부가 기능**: 호텔 예약 양도 중고거래, 고객센터, 이벤트 다트 게임, WebSocket 실시간 채팅, 예약 확인/QR 이메일 발송

### 관리자 및 마스터
- **역할 기반 접근 제어(RBAC)**: Customer / Admin / Master 권한 분리
- **운영 관리**: 호텔 등록 및 마스터 승인, 체크인/체크아웃 예약 관리, 고객 관리, 매출·예약 통계 리포트

---

## 기술 스택

| 영역 | 기술 |
| --- | --- |
| **Frontend** | Next.js 15 (App Router, Turbopack), React 19, Tailwind CSS v4, MUI, Lucide, Recharts |
| **State & Data** | Zustand, TanStack React Query, Axios |
| **Backend** | Spring Boot 3.5, Java 17, Gradle, Spring Security, JWT, OAuth2 |
| **Database & Cache** | MySQL 8.0, Flyway, Spring Data JPA, MyBatis, QueryDSL, Redis |
| **Infra & Tools** | Docker, Docker Compose, Nginx, AWS S3, EC2, GitHub Actions, Swagger/OpenAPI 3, Quartz, WebSocket |
| **External APIs** | Toss Payments SDK, Kakao Map API, 한국관광공사 Tour API, Gmail SMTP |

---

## 프로젝트 구조

```text
check-in/
├── .github/workflows/                  # CI(빌드 검증) 및 수동 CD(EC2 배포) 워크플로우
├── docs/images/                        # 시스템 아키텍처, ERD, 주요 화면 캡처
├── frontend/                           # Next.js 15 프론트엔드
│   ├── src/
│   │   ├── app/                        # App Router 페이지 (hotel-search, hotel, reservation, mypage, admin, master, api)
│   │   ├── components/                 # 공용 및 도메인별 UI 컴포넌트 (hotel, payment, admin 등)
│   │   ├── lib/                        # Axios 설정 및 API 클라이언트
│   │   ├── stores/                     # Zustand 스토어 (customer, search, reservation, payment)
│   │   ├── hooks/                      # 커스텀 훅 (예약 잠금, 최근 본 호텔 등)
│   │   └── utils/                      # 유틸리티 함수
│   ├── nginx/                          # Nginx 리버스 프록시 설정
│   ├── Dockerfile / docker-compose.yml
│   └── .env.example
└── backend/                            # Spring Boot 3.5 백엔드
    ├── src/main/
    │   ├── java/com/sist/backend/
    │   │   ├── config/                 # Security, MyBatis, Redis, Swagger 설정
    │   │   ├── controller/             # REST API 컨트롤러 (hotel, reservation, payment, customer, admin)
    │   │   ├── service/                # 비즈니스 로직 (예약 락, 결제, 중고거래 등)
    │   │   ├── repository/             # JPA Repository & MyBatis Mapper
    │   │   ├── entity/                 # JPA 엔티티
    │   │   ├── dto/                    # 요청/응답 DTO
    │   │   ├── jwt/ & security/        # JWT 및 OAuth2 보안 설정
    │   │   └── util/                   # 유틸리티
    │   └── resources/db/migration/     # Flyway 스키마 마이그레이션 (V1 ~ V66)
    ├── v1.sql                          # 초기 DB 스키마
    ├── Dockerfile / docker-compose.yml
    └── .env.example
```

---

## 시작하기

### 필수 요구사항
- **Frontend**: Node.js 18+
- **Backend**: Java 17+, MySQL 8.0, Gradle 8+, Redis (선택)

### 1. 백엔드 실행 (`backend/`)
```bash
cd backend
cp .env.example .env   # DB, JWT, Toss, OAuth2, S3, SMTP 등 환경 변수 설정
./gradlew bootRun
```
- API 서버: `http://localhost:8888`
- Swagger UI: `http://localhost:8888/swagger-ui.html`
- OpenAPI JSON: `http://localhost:8888/api-docs`

### 2. 프론트엔드 실행 (`frontend/`)
```bash
cd frontend
npm install
cp .env.example .env.local   # API URL, Toss, Kakao Map, Tour API 키 등 설정
npm run dev
```
- 개발 서버: `http://localhost:3333`

---

## 주요 API 엔드포인트

| 도메인 | Method | Endpoint | 설명 |
| --- | --- | --- | --- |
| **호텔** | `GET` | `/api/hotels`, `/api/hotels/{contentId}`, `/api/hotels/{contentId}/rooms` | 호텔 목록·상세·객실 조회 |
| **호텔** | `POST` | `/api/hotel/search` | 조건별 호텔 검색 |
| **예약** | `POST` / `GET` / `DELETE` | `/api/reservation`, `/api/reservation/{reservationIdx}` | 객실 예약·조회·취소 |
| **결제** | `POST` | `/api/payment/verify`, `/api/payment/cancel` | 결제 검증 및 취소 |
| **사용자** | `POST` / `GET` | `/api/customer/signup`, `/api/customer/login`, `/api/customer/me` | 회원가입·로그인·내 정보 |

---

## 빌드 및 검증

```bash
# Backend 컴파일 및 테스트
cd backend
./gradlew compileJava compileTestJava
./gradlew test

# Frontend 린트 및 프로덕션 빌드
cd frontend
npm run lint
npm run build
```
