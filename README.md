# 체크인 (Check-In)

> 호텔 예약 및 양도 거래 플랫폼 — **쌍용교육센터 11기 최종 팀 프로젝트 평가 1위**  
> 개발 기간: `2025.10.13 ~ 2025.11.14` | 팀 구성: 5인 (풀스택 개발 · 인프라 구축)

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

- **예약·양도 거래 동시성 제어**: 객실 결제 진입 전 Redis 예약 락(최대 10분 TTL), 다이닝 날짜·시간대별 Redis 정원 카운터, 토스 승인 후 양도 거래 저장 단계의 Redis 락 + DB 비관적 락(`PESSIMISTIC_WRITE`) 구현
- **비동기 병렬 조회**: 마스터 대시보드 독립 통계 5종 `CompletableFuture` 병렬 조회 적용
- **DB 스키마 형상 관리**: Flyway 버전 SQL 66개(`V1` ~ `V66`)로 스키마 변경 및 객실 검색 인덱스 관리
- **인프라 및 CI/CD 구축**: Nginx 리버스 프록시(동일 도메인 API·OAuth2 프록시 및 `X-Forwarded-Proto` 전달), Docker Compose 환경 구성, GitHub Actions CI(백엔드 자동 테스트) 및 수동 CD 파이프라인 구축

---

## 핵심 트러블슈팅 및 기술적 의사결정

### 1. 예약·양도 거래 동시성 제어 (Redis 락 + DB 비관적 락)
- **객실 예약**: 객실 결제 진입 전에 예약 기간의 겹침을 확인하고, 최초 잠금 기준 최대 10분의 Redis 예약 락([`ReservationLockService`](backend/src/main/java/com/sist/backend/service/ReservationLockService.java))을 적용했습니다.
- **다이닝 예약**: 날짜·시간대별 Redis 정원 카운터로 예약 인원을 관리합니다.
- **양도 거래 결제 저장**: 토스페이먼츠 승인 후 양도 거래를 저장할 때([`UsedHotelTradeService#createPayment`](backend/src/main/java/com/sist/backend/service/hotel/UsedHotelTradeService.java)), 결제 키 기반 Redis 락([`UsedPaymentLockService`](backend/src/main/java/com/sist/backend/service/UsedPaymentLockService.java))과 거래 행의 DB 비관적 락([`UsedTradeRepository#findByIdForUpdate`](backend/src/main/java/com/sist/backend/repository/UsedTradeRepository.java), `PESSIMISTIC_WRITE`)을 적용하고 결제·거래 상태를 재검증해 DB 중복 저장을 방어했습니다.
- **결제 예외 및 취소 처리**: 결제 처리 중 예외가 발생하면 로컬 DB 변경을 롤백하며, 예약 취소 요청에는 토스 취소·환불 API를 연동했습니다.

### 2. GitHub Actions CI/CD 파이프라인 분리 및 보안 개선 (**배포 시간 `20m 32s` → `1m 39s` 단축**)
- **사전 빌드 및 압축 전송**: 초기 개별 파일 `scp` 복사 + EC2 중복 빌드 구조(`20m 32s` / `22m 1s`)에서 GitHub Actions 러너 사전 빌드(JAR·`.next`) 후 `tar.gz` 단일 아카이브 전송 방식으로 전환해 **배포 시간을 `1m 39s` / `1m 43s`로 단축**했습니다.

  <img src="docs/images/deploy-time-improvement.png" alt="GitHub Actions 배포 시간 단축" width="220" />

- **워크플로우 정비 및 보안 강화**: 하위 디렉터리에 있던 워크플로우를 루트 [`.github/workflows/`](.github/workflows)로 통합해 **백엔드 테스트 CI(자동)**와 **EC2 배포 CD(수동 `workflow_dispatch`)**를 분리했습니다. 배포 스크립트에서 전역 쓰기 권한(`chmod 777`)과 `StrictHostKeyChecking=no`를 제거하고, 환경 파일 권한을 `600`으로 제한하며 Ubuntu 호환 `stat -c%s`로 수정했습니다.

### 3. 마스터 대시보드 통계 병렬 조회 (`CompletableFuture`)
- 마스터 대시보드에서 조회하는 독립 통계 5종(총매출, 예약 수, 활성 호텔 수, 신규 호텔 수, 신규 고객 수)을 [`StatisticsService`](backend/src/main/java/com/sist/backend/service/StatisticsService.java)에서 `CompletableFuture.supplyAsync`와 `allOf`로 병렬 조회했습니다.

### 4. Nginx 리버스 프록시 기반 동일 도메인 API · OAuth2 연동
- Nginx 리버스 프록시([`default.conf.template`](frontend/nginx/default.conf.template))에서 백엔드 API(`/api/`)와 OAuth2 시작·콜백 경로(`/oauth2/`, `/login/oauth2/`)를 프런트와 동일한 도메인으로 프록시하고, `X-Forwarded-Proto` 헤더로 HTTPS 프로토콜 정보를 Spring에 전달하도록 구성했습니다.

### 5. Flyway 기반 팀 DB 스키마 버전 관리
- Flyway 버전 SQL 66개([`db/migration`](backend/src/main/resources/db/migration), `V1` ~ `V66`)로 팀원 간 스키마 변경을 코드와 함께 관리하고, 객실 검색 등에 사용하는 인덱스를 마이그레이션에 포함했습니다.

---

## 주요 기능

### 호텔 검색 및 예약
- **검색 및 필터링**: 지역, 날짜, 인원, 가격, 카테고리, 편의시설 기반 검색
- **호텔 상세**: 이미지 갤러리, 위치(카카오 맵), 리뷰, 실시간 조회수 갱신
- **객실 및 다이닝 예약**: 날짜별 객실 예약(Redis 예약 락), 레스토랑 타임슬롯 예약(Redis 정원 카운터)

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
| **호텔** | `GET` | `/api/hotels/{contentId}`, `/api/hotels/{contentId}/rooms`, `/api/hotels/{contentId}/rooms/availability` | 호텔 상세·객실·예약 가능 여부 조회 |
| **예약** | `GET` / `POST` | `/api/reservations/{reservIdx}/detail`, `/api/reservations/{reservIdx}/cancel` | 객실 예약 상세 조회 및 취소 |
| **결제** | `POST` / `GET` | `/api/payments/confirm`, `/api/payments/{orderId}` | 토스페이먼츠 결제 승인 및 내역 조회 |
| **사용자** | `POST` | `/api/login/signup`, `/api/login` | 회원가입 및 로그인 |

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
