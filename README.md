# Deployment System 프로젝트

## 개요
`Deployment System`은 원본 저장소(MongoDB, MySQL)의 학습 데이터(커리큘럼)를 대상 시스템(온라인캠퍼스, 부트캠프)으로 배포하는 모듈화된 애플리케이션입니다. 서비스(`deployment-service`, `target-agent`, `config-service`, 만드는 중인 `authoring-service`)와 공통 모듈(`common`), 공용 인프라 모듈(`infrastructure`)로 구성되어 있으며, Kafka, MongoDB, PostgreSQL 등의 인프라를 활용합니다.

서비스 간 통신은 **Transactional Outbox** 패턴을 기반으로 하며, 메시지 계약(Avro 스키마)은 별도 모듈로 분리해 서비스들이 아티팩트로 공유합니다.

## 프로젝트 목적
- **데이터 전송**: 원본 데이터를 조회해 청크 단위로 나눠 대상 서비스로 보낸다.
- **데이터 마이그레이션**: 받은 데이터를 대상 시스템 DB에 반영한다.
- **모듈화**: 헥사고날 아키텍처로 도메인과 어댑터를 분리한다.
- **신뢰성 있는 메시징**: Outbox 패턴으로 DB 변경과 메시지 발행의 일관성을 보장한다.

## 진행 상태
학습·포트폴리오용으로 진행 중인 프로젝트입니다. 목표는 운영자가 커리큘럼을 골라 대상에 **배포하고 들어간 것까지 확인하는 시스템**을 완성하고 Kubernetes에 배포하는 것입니다. 사가는 뒤로 미뤘습니다([ADR 0003](docs/adr/0003-defer-saga.md)).
- 남은 작업과 설계: [`docs/ROADMAP.md`](docs/ROADMAP.md)
- 설계 결정 기록(ADR): [`docs/adr/`](docs/adr/)
- 도메인 설계: [`docs/domain/`](docs/domain/) (용어집, 컨텍스트 맵, 모델, 이벤트와 메시지, 저작 모델)
- 시스템 설계: [`docs/system/architecture.md`](docs/system/architecture.md), 원본 읽기 흐름: [`docs/system/source-read.md`](docs/system/source-read.md), 저작 서비스: [`docs/system/authoring.md`](docs/system/authoring.md)
- 화면 설계: [`docs/ui/screens.md`](docs/ui/screens.md), 기획과 API 목록: [`docs/console-plan.md`](docs/console-plan.md)

## 기술 스택
- **언어**: Java 21
- **빌드 도구**: Maven (Maven Wrapper 포함)
- **프레임워크**: Spring Boot 3.3, Spring Cloud Config
- **메시징**: Kafka, Schema Registry
- **데이터베이스**: MongoDB, MariaDB/MySQL, PostgreSQL
- **컨테이너**: Docker (Docker Compose 사용)
- **배포**: Kubernetes, Argo CD (Kustomize, Image Updater), Jenkins
- **이미지 빌드**: Jib (`eclipse-temurin:21-jre` 베이스)
- **화면**: React 19, TypeScript, Vite, Tailwind CSS, TanStack Query (nginx 컨테이너로 배포)
- **테스트**: JUnit 5, Testcontainers(Postgres), Vitest
- **기타**: Avro 데이터 직렬화

## 프로젝트 구조
프로젝트는 여러 모듈로 나뉘어 있으며, 각 모듈은 `src/main/java`와 `src/test/java`로 소스와 테스트 코드를 분리합니다. 서비스 모듈은 헥사고날 아키텍처를 따라 도메인(`domain-core`, `application-service`)과 어댑터(`dataaccess`, `messaging`, `cache` 등)를 분리합니다. 주요 모듈은 다음과 같습니다:

### 1. `common`
- **`common-application`**: 애플리케이션 핸들러 및 공통 로직.
- **`common-dataaccess`**: 데이터 액세스 레이어(엔티티, 리포지토리 등).
- **`common-domain`**: 도메인 모델(엔티티, 값 객체, 예외).

### 2. `target-agent`
- **`target-agent-container`**: 메인 설정(어노테이션, AOP, 데이터소스 라우팅).
- **`target-agent-dataaccess`**: 챕터, 코스, 마이그레이션 정보 관리.
- **`target-agent-domain`**
  - **`target-agent-domain-core`**: 도메인 모델 및 핵심 로직.
  - **`target-agent-application-service`**: 유스케이스 및 포트 정의.
- **`target-agent-messaging`**: Kafka 요청 리스너와 결과 응답 퍼블리셔.

### 3. `deployment-service`
- **`deployment-application`**: REST API. 전송 접수와 조회 API(아래 표)를 제공합니다.
- **`deployment-container`**: 메인 설정 및 서비스.
- **`deployment-dataaccess`**: 전송 및 자재 데이터 관리.
- **`deployment-domain`**
  - **`deployment-domain-core`**: 전송 관련 도메인 모델 및 핵심 로직.
  - **`deployment-application-service`**: 유스케이스, 포트, Outbox 처리.
- **`deployment-messaging`**: 아웃박스 메시지 퍼블리셔와 결과 응답 리스너.

#### 전송 API
| 메서드 | 경로 | 설명 |
|---|---|---|
| `POST` | `/api/v1/deployments` | 배포 접수. 아웃박스에 저장까지 하고 `202 Accepted` + `Location` 을 돌려줍니다. 같은 커리큘럼을 그 대상에 배포하는 중이면 `409` |
| `GET` | `/api/v1/deployments?status=&page=&size=` | 배포 목록(최신순, 청크 진행률 포함) |
| `GET` | `/api/v1/deployments/stats` | 상태별 배포 수 |
| `GET` | `/api/v1/deployments/{id}` | 배포 상세. 대상과 청크 결과를 담습니다 |
| `POST` | `/api/v1/deployments/{id}/retry` | 재전송. 실패한 청크만 같은 내용으로 다시 보냅니다. `202`, 실패가 아니면 `422`, 더 최근 배포가 있거나 내용이 지워졌으면 `409` ([재전송](docs/domain/retry.md)) |
| `GET` | `/api/v1/source-configs` | 원본 저장소 설정 목록(접속 계정 제외) |
| `GET` | `/api/v1/source-configs/{id}/curriculums?q=&page=&size=` | 원본의 커리큘럼 목록(커리큘럼 ID나 제목으로 검색) |
| `GET` | `/api/v1/source-configs/{id}/curriculums/{curriculumId}` | 커리큘럼 트리(과목까지), 단계별 개수, 예상 청크 수 |
| `GET` | `/api/v1/curriculums/{curriculumId}/deployments` | 대상별 마지막 배포. 아직 빈 목록을 돌려줍니다 |
| `GET` | `/api/v1/targets` | 대상 목록. 지금은 임시 목록(`TargetCatalog`)으로 답합니다 |

접수(`POST`)의 `sourceId`에는 **커리큘럼 ID**(예: `CUR123`)를 보냅니다. 접수하면 뼈대 청크만 아웃박스에 들어가고, 대상이 뼈대를 반영했다는 결과가 오면 과목 청크들이 이어서 나갑니다.

### 4. `deployment-console`
콘텐츠 운영자가 저작 DB의 커리큘럼을 서비스 시스템에 배포하는 화면입니다. Maven 빌드와 분리된 npm 프로젝트입니다. 기획은 [`docs/console-plan.md`](docs/console-plan.md)에 있습니다.
- **대시보드**: 오늘 배포 건수, 진행 중, 확인이 필요한 실패, 원본·대상 연결 상태
- **원본 저장소**: 추가·수정·삭제, 연결 테스트, 사용 켜기/끄기
- **대상 시스템**: 연결 확인, 배포 허용 켜기/끄기, 대상별 최근 배포와 반영된 커리큘럼
- **콘텐츠**: 원본의 커리큘럼 검색, 트리 미리보기, 예상 청크 수, 대상별 배포 현황
- **새 배포**: 콘텐츠 → 대상 → 확인. 운영 환경은 확인 체크, 진행 중인 같은 배포는 막음
- **배포 이력·상세**: 상태·대상·기간·요청자 조건, 청크별 내용과 실패 사유, 실패 청크 재전송
- **대상 데이터 확인**: 대상에 실제로 들어간 트리를 원본과 개수·과목 단위로 비교
- **모의 데이터 모드**: 백엔드 없이 브라우저 안에서 위 흐름이 모두 돕니다. 만든 데이터는 브라우저에 남고 사이드바에서 초기화합니다. `CUR-FAIL-01` 을 배포하면 청크 두 개가 실패하고, 호스트에 `down` 이 들어간 원본은 연결에 실패합니다.

> 실제 모드에서는 새 배포(원본·커리큘럼·대상 고르기, 접수)와 배포 이력·상세가 돕니다(2026-11-15). 원본 저장소 추가·수정·연결 테스트, 대상 연결 확인·켜기/끄기, 재전송, 대상 데이터 확인은 아직 백엔드에 API가 없습니다(기획 문서 4장).

### 5. `config-service`
- Spring Cloud Config 서버. 각 서비스의 설정 파일을 중앙에서 제공합니다.

### 6. `infrastructure`
- **`kafka/kafka-support`**: Kafka 에러 처리(재시도·DLT 등) 스프링 부트 자동 설정.
- **`message-contracts`**: 서비스 간 메시지 계약(Avro 스키마). 각 messaging 모듈이 아티팩트에서 스키마를 꺼내 자기 클래스를 만듭니다. ([ADR 0001](docs/adr/0001-message-contract-distribution.md))
- **`outbox`**: Transactional Outbox 상태 및 스케줄러.
- **`docker-compose`**: 로컬 개발용 Kafka, Zookeeper, MongoDB, MySQL, PostgreSQL 설정.
- **`k8s`**: Kubernetes 매니페스트(Kafka, MongoDB, MySQL, PostgreSQL, 서비스, Argo CD).
- **`jenkins`**: Jenkins Helm values 및 Maven 캐시 PVC.

### 7. `authoring-service` (만드는 중)
- 콘텐츠팀 대신 만든 저작 서비스(성격은 LCMS). 커리큘럼을 초안에서 고치고, 공개하면 판으로 고정합니다. 배포는 공개본만 읽습니다. ([ADR 0008](docs/adr/0008-authoring-service.md))
- 모듈은 deployment-service를 따릅니다: `authoring-container`, `authoring-domain`(`authoring-domain-core`, `authoring-application-service`), `authoring-dataaccess`(Mongo), `authoring-application`(REST API).
- 로컬 포트 8002. 메인 클래스 `AuthoringServiceApplication`. Mongo `learningDB`를 씁니다.

## 설치 및 실행 방법
1. **필수 소프트웨어 설치**
   - Java 21 이상
   - Maven (또는 동봉된 `mvnw` 사용)
   - Docker 및 Docker Compose

2. **프로젝트 클론**
   ```bash
   git clone https://github.com/brunosong/transfersystem.git
   cd transfersystem
   ```

3. **빌드**
   ```bash
   ./mvnw clean install
   ```
   messaging 모듈은 `message-contracts` 아티팩트에서 스키마를 꺼내므로, 처음에는 `install`을 한 번 돌린 뒤에 `test` 등 다른 목표를 실행합니다.

   컨테이너 이미지는 빌드 단계에 묶여 있지 않으므로 필요할 때만 Jib으로 만듭니다.
   ```bash
   # (먼저 ./mvnw install 로 모듈들이 로컬 저장소에 있어야 한다)
   # 로컬 도커 데몬에 이미지 생성
   ./mvnw -pl deployment-service/deployment-container jib:dockerBuild
   # 레지스트리로 푸시
   ./mvnw -pl deployment-service/deployment-container jib:build
   ```

4. **인프라 실행**

   DB 비밀번호는 저장소에 넣지 않습니다. 처음 한 번 `.env.example` 을 `.env` 로 복사하고 값을 채웁니다. `.env` 는 커밋하지 않습니다.
   ```bash
   cd infrastructure/docker-compose
   cp .env.example .env   # 처음 한 번. 값을 채운다
   # 주키퍼
   docker-compose -f common.yml -f zookeeper.yml up -d
   # 카프카 (브로커 1대 + 스키마 레지스트리)
   docker-compose -f common.yml -f kafka_cluster.yml up -d
   # 카프카 토픽 초기화
   docker-compose -f common.yml -f init-kafka.yml up -d
   # Kafka UI (http://localhost:8989). 토픽에 오간 Avro 메시지를 JSON 으로 풀어서 본다
   docker-compose -f common.yml -f kafka_ui.yml up -d
   # 데이터베이스 (필요한 것만 실행)
   # Mongo는 트랜잭션을 쓰려고 단일 노드 레플리카 셋(rs0)으로 뜬다. 처음에는 헬스체크가 rs.initiate()를 해 주므로 healthy가 될 때까지 기다린다
   docker-compose -f mongodb.yml up -d
   docker-compose -f mysql.yml up -d
   docker-compose -f postgres.yml up -d
   ```

5. **서비스 실행 (로컬)**
   IntelliJ에서 각 `*-container` 모듈의 애플리케이션을 `local` 프로파일로 띄우거나, 메이븐으로 띄웁니다.
   서비스는 DB 비밀번호(`POSTGRES_PASSWORD`, `MONGO_ROOT_PASSWORD`)를 설정에 값 없이 적어 두고, 커밋하지 않는 `application-local-secret.yml` 에서 채웁니다. 처음 한 번 각 `*-container` 의 `src/main/resources/application-local-secret.yml.example` 을 `application-local-secret.yml` 로 복사하고 `.env` 와 같은 값을 넣습니다. 없으면 서비스가 뜨지 않습니다(환경 변수로 넣어도 됩니다).
   ```bash
   # deployment-service (http://localhost:8080)
   ./mvnw -pl deployment-service/deployment-container org.springframework.boot:spring-boot-maven-plugin:3.3.5:run -Dspring-boot.run.profiles=local
   # target-agent (http://localhost:8001). local 프로파일은 대상 DB로 메모리 H2 를 써서, 끄면 반영된 데이터가 사라집니다
   # 반영된 데이터는 콘솔의 [대상 DB] 화면(http://localhost:5173/target-db)에서 표 그대로 봅니다. local 프로필에서만 열립니다
   # SQL 을 직접 치려면 H2 콘솔(http://localhost:8001/h2-console)에서 봅니다. JDBC URL 은 jdbc:h2:mem:online_campus_dev 처럼 넣고 사용자는 sa, 비밀번호는 비웁니다
   ./mvnw -pl target-agent/target-agent-container org.springframework.boot:spring-boot-maven-plugin:3.3.5:run -Dspring-boot.run.profiles=local
   ```
   - Kafka는 Zookeeper가 다 뜬 뒤에 띄웁니다. 함께 띄우면 브로커가 Zookeeper에 붙지 못하고 꺼질 수 있습니다.
   - 배포가 읽을 커리큘럼은 저작 서비스(http://localhost:8002)가 공개한 것뿐입니다. 처음에는 시드를 한 번 넣습니다. 커리큘럼 5개를 만들고 공개하며, 이미 있으면 멈춥니다.
     ```bash
     node infrastructure/seed/seed-curricula.mjs
     ```
   - `deployment-service` 의 Flyway 시드(`db/seed/*/V2__seed_source.sql`)에 있는 원본 저장소 비밀번호는 운영자가 화면에서 등록하는 접속 정보를 흉내 낸 로컬 시드 값입니다. 이미 적용된 마이그레이션이라 고치지 않습니다.
   - 아웃박스에 쌓이기만 하고 Kafka로 나가지 않게 보려면 실행 인자에 `--deployment-service.outbox-scheduler.initial-delay=86400000`(첫 실행을 하루 뒤로)을 넣습니다.

6. **화면(deployment-console) 실행**
   ```bash
   cd deployment-console
   npm install
   npm run dev:mock   # 백엔드 없이 모의 데이터로 실행 (http://localhost:5173)
   npm run dev        # 실제 서비스에 붙어서 실행
   ```
   개발 서버가 `/api` 와 `/healthcheck` 를 모두 deployment-service(기본 http://localhost:8080)로 넘기므로 CORS 설정은 필요 없습니다. 대상 목록(`/api/v1/targets`)도 deployment-service 가 답합니다. 다른 주소를 쓰려면 `DEPLOYMENT_SERVICE_URL` 환경 변수를 지정합니다.

   컨테이너 이미지는 nginx 가 정적 파일을 내보내고 `TARGET_AGENT_URL`, `DEPLOYMENT_SERVICE_URL` 로 프록시합니다. nginx 는 아직 `/api/v1/targets` 를 target-agent 로 보내므로, 대상 목록을 쓰려면 개발 서버와 같게 맞춰야 합니다(ROADMAP).
   ```bash
   docker build -t deployment-console deployment-console                         # 실제 API용
   docker build -t deployment-console:demo --build-arg API_MODE=mock deployment-console  # 시연용
   ```

7. **Kubernetes 설정**
   - Kubernetes 클러스터에 배포하려면 `infrastructure/k8s` 디렉토리의 설정 파일을 사용합니다.
   - 인프라 리소스는 `kubectl apply -f infrastructure/k8s/<리소스>/` 명령어로 배포합니다.
   - 서비스는 Argo CD가 `infrastructure/k8s/services`의 Kustomize 설정을 기준으로 배포합니다.
   - 매니페스트의 비밀번호는 모두 `change-me` 자리 표시자입니다(Secret 은 base64 로 인코딩한 `change-me`). 설치할 때 실제 값으로 바꿉니다. 지금은 k8s 에 올려 쓰지 않습니다.
