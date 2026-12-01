# 커리큘럼 배포 시스템 (transfersystem)

교육 콘텐츠의 커리큘럼(학년 → 학기 → 과목 → 단원 → 차시)을 여러 서비스(온라인캠퍼스, 부트캠프 × DEV, PROD)의 DB에 **배포하고, 대상에 실제로 들어갔는지까지 책임지는** 시스템입니다.

실무에서 다뤘던 학습 데이터 이관을 소재로, 같은 문제를 처음부터 다시 설계한 학습·포트폴리오 프로젝트입니다(실무 시스템이 아닙니다). 그때 겪었거나 풀지 못하고 남겨 둔 질문에서 출발했습니다.
- 100건을 보내다 95건에서 실패하면? → 청크마다 결과를 받고, 실패한 청크만 다시 보낸다
- 순서가 지켜져야 하는 데이터는? → 커리큘럼 × 대상을 메시지 키로 써서 한 파티션에 모은다
- 두 사람이 같은 대상에 동시에 밀어 넣으면? → 진행 중인 배포는 하나만, DB 인덱스로 막는다
- 고치는 중인 콘텐츠가 나가면? → 저작에서 초안과 공개본을 나누고 공개본만 배포한다

설계 과정은 [ADR](docs/adr/)과 [도메인](docs/domain/)·[화면](docs/ui/)·[시스템](docs/system/) 문서에 남겼습니다. 서비스 모듈 레이아웃(헥사고날), 아웃박스 골격, Kafka 공통 모듈과 Avro 설정은 오픈소스 예제 food-ordering-system의 구조를 보고 배우며 가져왔고, 도메인 모델과 흐름은 새로 설계했습니다.

- 서비스 3개(배포, 저작, 대상 에이전트)와 화면 1개, Kafka로 잇는 MSA
- 배포는 "보냈다"가 아니라 **대상이 돌려준 결과**로 끝난다
- DB 저장과 메시지 발행은 **Transactional Outbox**로 맞추고, 실패한 청크만 **같은 내용으로 다시 보낸다**

<!-- 화면 사진 자리: 배포 상세(청크 격자, 재전송), 새 배포, 대상 DB. 나중에 docs/images/ 에 넣는다 -->

## 한눈에 보기

```mermaid
flowchart LR
    OP([운영자]) --> CON

    subgraph UI["화면"]
        CON["deployment-console<br/>React · TanStack Query<br/>배포 · 저작 · 대상 DB"]
    end

    subgraph AUTH["저작 서비스 (authoring-service)"]
        direction TB
        DRAFT["초안<br/><code>skeleton_drafts</code><br/><code>subject_drafts</code>"]
        PUB["공개본 (판마다 고정)<br/><code>curriculum_versions</code><br/><code>published_curricula</code>"]
        DRAFT -- 공개 --> PUB
    end

    subgraph DEP["배포 서비스 (deployment-service)"]
        direction TB
        D1["배포 · 청크<br/><code>deployment</code><br/><code>deployment_chunk</code>"]
        D2["청크 내용 (접수 때 고정)<br/><code>deployment_chunk_payload</code>"]
        D3["아웃박스<br/><code>deployment_outbox</code>"]
        D1 --- D2 --- D3
    end

    subgraph KAFKA["Kafka"]
        direction TB
        T1["<code>deployment-apply-command</code><br/>반영 명령 · 키: 대상:환경:커리큘럼"]
        T2["<code>deployment-apply-result</code><br/>반영 결과 · 키: 배포 ID"]
    end

    subgraph AGENT["대상 에이전트 (target-agent)"]
        A1["대상별 어댑터<br/>멱등 저장 (있으면 고치고 없으면 넣음)"]
    end

    subgraph TGT["대상 DB 4개"]
        direction TB
        OC["온라인캠퍼스 DEV · PROD<br/><code>grade · semester · subject · unit · lesson</code>"]
        BC["부트캠프 DEV · PROD<br/><code>program · term · course · chapter</code>"]
    end

    CON -- REST --> D1
    CON -- REST --> DRAFT
    PUB -- 공개본만 읽음 --> D1
    D3 -- 스케줄러 1초 --> T1
    T1 --> A1
    A1 --> OC
    A1 --> BC
    A1 -- 청크마다 결과 --> T2
    T2 --> D1

    classDef src fill:#f3f4f6,stroke:#9ca3af,color:#111
    classDef table fill:#eff6ff,stroke:#93c5fd,color:#111
    classDef core fill:#fff7ed,stroke:#f59e0b,color:#111
    classDef target fill:#ecfdf5,stroke:#6ee7b7,color:#111
    class OP,CON src
    class DRAFT,PUB,T1,T2 table
    class D1,D2,D3 core
    class A1,OC,BC target
```

| 서비스 | 하는 일 | 저장소 |
|---|---|---|
| `deployment-service` (핵심) | 배포를 접수하고 청크로 나눠 보내고, 결과를 모아 끝났는지 정한다. 재전송, 응답 기한도 여기서 | PostgreSQL |
| `authoring-service` | 콘텐츠팀 대신 커리큘럼을 만든다. 초안에서 고치고 공개하면 판으로 고정한다 | MongoDB (레플리카 셋) |
| `target-agent` | 서비스 팀 대신 반영 명령을 받아 대상 DB에 넣고 결과를 돌려준다 | 대상 DB 4개 |
| `deployment-console` | 운영자 화면. 사이드바에서 배포, 저작, 대상 DB 서비스를 고른다 | |

## 배포 한 건이 끝나기까지

커리큘럼 하나를 **뼈대 청크 1개(학년·학기)** 와 **과목 청크 N개**로 나눠 보냅니다. 대상은 학기가 있어야 과목을 저장할 수 있어서, 과목은 뼈대가 반영된 뒤에 나갑니다(불변식 3).

```mermaid
flowchart LR
    A["① 접수<br/>POST /deployments"] --> B["② 공개본 읽기<br/>청크로 나눔<br/>뼈대 1 + 과목 N"]
    B --> C["③ 한 트랜잭션으로 저장<br/><code>deployment</code> IN_PROGRESS<br/><code>deployment_chunk</code><br/><code>deployment_chunk_payload</code><br/><code>deployment_outbox</code> 뼈대만"]
    C --> D["④ 뼈대 발행<br/>Kafka"]
    D --> E["⑤ 대상이 뼈대 반영<br/>APPLIED 결과"]
    E --> F["⑥ 과목 청크 N개<br/>아웃박스에 넣고 발행"]
    F --> G["⑦ 과목 결과가<br/>하나씩 모임"]
    G --> H{"모든 청크<br/>APPLIED?"}
    H -- 예 --> S(["SUCCEEDED"])
    H -- 기다릴 청크 없는데 실패가 있음 --> X(["FAILED<br/>재전송 가능"])

    classDef step fill:#eff6ff,stroke:#93c5fd,color:#111
    classDef db fill:#fff7ed,stroke:#f59e0b,color:#111
    classDef ok fill:#ecfdf5,stroke:#10b981,color:#111
    classDef bad fill:#fef2f2,stroke:#f87171,color:#111
    class A,B,D,E,F,G step
    class C db
    class S ok
    class X bad
```

배포(`Deployment`)는 청크 상태를 보고 스스로 끝났는지 정합니다. 서비스 코드가 상태를 바꾸지 않습니다. 자세한 규칙은 [도메인 모델](docs/domain/model.md)에 있습니다.

## DB 저장과 Kafka 발행을 맞추는 법: Transactional Outbox

배포 저장과 Kafka 발행은 한 트랜잭션으로 묶을 수 없습니다. 그래서 보낼 메시지를 **같은 DB의 아웃박스 표에 같은 트랜잭션으로** 넣고, 스케줄러가 따로 읽어 보냅니다([ADR 0004](docs/adr/0004-transactional-outbox.md)).

```mermaid
flowchart LR
    subgraph TX["한 트랜잭션"]
        direction TB
        W1["배포·청크 상태 바꾸기"]
        W2["아웃박스 행 넣기<br/>내용 대신 참조만<br/>배포 ID · 청크 번호 · 시도"]
    end

    subgraph SCH["아웃박스 스케줄러 (1초마다)"]
        direction TB
        R1["순번(seq) 순서로 읽기"]
        R2["내용 표에서 청크 내용 읽기<br/><code>deployment_chunk_payload</code>"]
        R3["Kafka로 보내고<br/>행마다 브로커 응답 확인"]
        R1 --> R2 --> R3
    end

    TX --> R1
    R3 -- 성공 --> OK["행을 보냄으로 표시"]
    R3 -- 일시적 실패 --> STOP["같은 키의 뒤 행도 멈춤<br/>순서가 뒤집히지 않게"]

    classDef tx fill:#fff7ed,stroke:#f59e0b,color:#111
    classDef sch fill:#eff6ff,stroke:#93c5fd,color:#111
    classDef ok fill:#ecfdf5,stroke:#10b981,color:#111
    classDef bad fill:#fef2f2,stroke:#f87171,color:#111
    class W1,W2 tx
    class R1,R2,R3 sch
    class OK ok
    class STOP bad
```

순서를 지키는 장치는 셋입니다.
- **메시지 키**(`대상 시스템:환경:커리큘럼 ID`): 같은 커리큘럼 × 대상은 한 파티션으로 갑니다.
- **순번**: 넣은 순서대로 읽습니다.
- **행마다 응답 확인**: 앞 행이 실패하면 뒤 행이 앞지르지 않습니다.

## 실패는 두 종류, 재전송은 사람이 누른다

```mermaid
stateDiagram-v2
    direction LR
    [*] --> WAITING: 과목 청크 (뼈대 기다림)
    [*] --> SENT: 뼈대 청크
    WAITING --> SENT: 뼈대 반영됨
    SENT --> APPLIED: 성공 결과
    SENT --> FAILED: 거절 결과 (REJECTED)
    SENT --> FAILED: 응답 기한 지남 (NO_REPLY)
    FAILED --> APPLIED: 늦게 온 성공은 받아들임
    FAILED --> SENT: 운영자가 재전송 (시도 +1, 같은 내용)
    APPLIED --> [*]
```

| 실패 종류 | 뜻 | 화면 표시 |
|---|---|---|
| `REJECTED` | 대상이 "못 했다"고 알려 왔다 | 대상이 거절함 |
| `NO_REPLY` | 응답 기한(기본 10분) 안에 결과가 없었다. **들어갔는지 모르는 상태** | 응답 없음 |

재전송은 원본을 다시 읽지 않고 **접수 때 저장한 내용**을 그대로 보냅니다(불변식 4). 대상이 멱등하게 저장하므로 이미 들어간 청크를 다시 보내도 안전합니다. 자동 재전송은 없습니다. 원인을 모르고 계속 보내면 대상 DB만 괴롭히기 때문입니다([재전송](docs/domain/retry.md)).

## 동시 요청은 DB가 막는다

같은 커리큘럼을 같은 대상에 두 번 동시에 배포하면 대상에서 내용이 섞입니다. 그래서 **커리큘럼 × 대상마다 진행 중인 배포는 하나**(규칙 A)로 막습니다.

```mermaid
flowchart LR
    R1["요청 1"] --> PRE
    R2["요청 2 (동시)"] --> PRE
    PRE{"진행 중인 배포가<br/>있나? (조회)"}
    PRE -- 있음 --> E1(["409 + 진행 중인 배포 ID<br/>화면이 그 배포로 가는 링크를 보임"])
    PRE -- 없음 --> SAVE["저장"]
    SAVE --> IDX{"부분 유니크 인덱스<br/>(curriculum_id, target_id)<br/>WHERE deployment_status = IN_PROGRESS"}
    IDX -- 먼저 들어온 쪽 --> OK(["202 접수"])
    IDX -- 늦은 쪽 --> E2(["409"])

    classDef req fill:#f3f4f6,stroke:#9ca3af,color:#111
    classDef chk fill:#fff7ed,stroke:#f59e0b,color:#111
    classDef ok fill:#ecfdf5,stroke:#10b981,color:#111
    classDef bad fill:#fef2f2,stroke:#f87171,color:#111
    class R1,R2 req
    class PRE,SAVE,IDX chk
    class OK ok
    class E1,E2 bad
```

조회는 친절한 안내(어느 배포와 부딪혔는지)를 위한 것이고, 정확성은 인덱스가 지킵니다. 두 요청이 조회를 동시에 통과해도 인덱스에서 하나만 남습니다. 같은 배포를 두 처리가 동시에 고치는 경우는 낙관적 락(`@Version` + `OPTIMISTIC_FORCE_INCREMENT`)으로 막고, 역시 409를 돌려줍니다.

## 가장 중요한 결정 5개

| 결정 | 왜 | 문서 |
|---|---|---|
| 대상 반영은 배포 밖의 **대상 에이전트**에 둔다 | 배포는 "대상 연동 계약"만 알고, 서비스 팀이 자기 컨슈머로 바꿔 끼울 수 있게 | [ADR 0002](docs/adr/0002-target-agent.md) |
| 사가를 **미룬다** | 되돌릴 업무 이유가 없다. 대신 멱등한 재전송으로 맞춘다 | [ADR 0003](docs/adr/0003-defer-saga.md) |
| **Transactional Outbox**로 발행한다 | DB 저장과 Kafka 발행이 어긋나지 않게 | [ADR 0004](docs/adr/0004-transactional-outbox.md) |
| 청크 내용을 **Kafka 메시지에 직접 싣는다**. 과목 청크가 상위를 싣는 안은 **기각**하고 뼈대 먼저를 지킨다 | 대상이 원본 저장소에 접근할 필요 없이 계약 하나만 알게. 실제 학년은 칸이 많아 과목마다 상위를 실으면 무겁다 | [ADR 0005](docs/adr/0005-chunks-on-kafka.md), [ADR 0007](docs/adr/0007-independent-chunks.md) |
| 저작에서 **초안과 공개본을 나눈다** | 반쯤 고친 커리큘럼이 배포되지 않게, 동시 수정은 낙관적 잠금으로 | [ADR 0008](docs/adr/0008-authoring-service.md) |

## 알고 있는 한계

| 한계 | 어떻게 고칠지 |
|---|---|
| 원본에서 지운 과목이 대상에 남는다 | 뼈대 결과에 빠진 과목을 싣고 대상이 지우는 방향을 검토한다 |
| 자동 E2E 테스트가 없다 | 손으로 돌린 시나리오(정상, 재전송, 409)를 Testcontainers로 자동화한다 |
| 대상이 오류 종류를 구분하지 않는다 | 잠깐의 오류는 그 자리에서 다시 하고, 데이터 오류만 거절로 보낸다 |
| 토픽 하나를 모든 대상이 같이 쓴다 | 한 대상이 느리면 같은 파티션의 다른 대상도 밀린다. 대상별 토픽을 검토한다 |
| 대상 DB 쓰기를 `Thread.sleep`으로 늦춘다 | 실제 DB 시간을 흉내 낸 것이다. 실험으로 가져오는 간격을 정한다([ADR 0010](docs/adr/0010-throttle-target-db-writes.md), 실험 중) |
| 로그인이 없다 | 화면에서 요청자 이름만 고른다 |

## 문서

- 남은 작업: [`docs/ROADMAP.md`](docs/ROADMAP.md)
- 설계 결정 기록(ADR): [`docs/adr/`](docs/adr/)
- 도메인 설계: [`docs/domain/`](docs/domain/) (용어집, 컨텍스트 맵, 모델, 재전송, 이벤트와 메시지, 저작 모델)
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
- **`deployment-application`**: REST API. 배포 접수와 조회 API(아래 표)를 제공합니다.
- **`deployment-container`**: 메인 설정 및 서비스.
- **`deployment-dataaccess`**: 배포, 청크, 청크 내용, 아웃박스 표 접근(PostgreSQL)과 원본(Mongo) 읽기.
- **`deployment-domain`**
  - **`deployment-domain-core`**: 배포 도메인 모델(`Deployment`, 청크, 불변식)과 핵심 로직.
  - **`deployment-application-service`**: 유스케이스, 포트, Outbox 처리.
- **`deployment-messaging`**: 아웃박스 메시지 퍼블리셔와 결과 응답 리스너.

#### 배포 API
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

> 실제 모드에서는 새 배포, 배포 이력·상세, 재전송, 대상 DB 보기가 돕니다(2026-11-30). 원본 저장소 추가·수정·연결 테스트, 대상 연결 확인·켜기/끄기, 대상 데이터 비교는 아직 백엔드에 API가 없습니다(기획 문서 4장).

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
