# 체크인 (Check-In)

> 호텔 예약 플랫폼 — 쌍용교육센터 팀 프로젝트

**체크인(Check-In)**은 숙박시설 검색부터 객실·다이닝 예약, 결제, 리뷰, 중고거래, 관리자 운영까지 아우르는 종합 호텔 예약 플랫폼입니다.  
PC 기반 반응형 Next.js 프론트엔드와 Spring Boot 기반 RESTful 백엔드로 구성되어 있습니다.

> 기존 `check-in-frontend`와 `check-in-backend` 저장소를 커밋 이력을 유지한 채 하나로 통합한 모노레포입니다.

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
- **부가 기능**: 호텔 관련 중고거래, 고객센터, 이벤트 다트 게임, WebSocket 실시간 채팅, 예약 확인/QR 이메일 발송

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
├── frontend/                           # Next.js 15 프론트엔드
│   ├── src/
│   │   ├── app/                        # App Router 페이지 (hotel-search, hotel, reservation, mypage, admin, master, api)
│   │   ├── components/                 # 공용 및 도메인별 UI 컴포넌트 (hotel, payment, admin 등)
│   │   ├── lib/                        # Axios 설정 및 API 클라이언트
│   │   ├── stores/                     # Zustand 스토어 (customer, search, reservation, payment)
│   │   ├── hooks/                      # 커스텀 훅 (예약 잠금, 최근 본 호텔 등)
│   │   └── utils/                      # 유틸리티 함수
│   ├── nginx/                          # Nginx 설정
│   ├── Dockerfile / docker-compose.yml
│   └── .env.example
└── backend/                            # Spring Boot 3.5 백엔드
    ├── src/main/java/com/sist/backend/
    │   ├── config/                     # Security, MyBatis, Swagger 설정
    │   ├── controller/                 # REST API 컨트롤러 (hotel, reservation, payment, customer, admin)
    │   ├── service/                    # 비즈니스 로직
    │   ├── repository/                 # JPA Repository & MyBatis Mapper
    │   ├── entity/                     # JPA 엔티티
    │   ├── dto/                        # 요청/응답 DTO
    │   ├── jwt/ & security/            # JWT 및 OAuth2 보안 설정
    │   └── util/                       # 유틸리티
    ├── v1.sql                          # 초기 DB 스키마
    ├── Dockerfile / docker-compose.yml
    └── .env.example
```

---

## 시작하기

### 필수 요구사항
- **Frontend**: Node.js 18+
- **Backend**: Java 17+, MySQL 8.0, Gradle 7+, Redis (선택)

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

## 테스트 및 빌드

```bash
# Backend 테스트
cd backend
./gradlew test
./gradlew integrationTest

# Frontend 린트 및 프로덕션 빌드
cd frontend
npm run lint
npm run build
```
