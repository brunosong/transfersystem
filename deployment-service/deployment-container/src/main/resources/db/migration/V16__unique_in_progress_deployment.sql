-- 규칙 A: 커리큘럼 × 대상마다 진행 중인 배포는 하나(도메인 모델 5장).
-- 접수할 때 조회만 하면 동시에 온 두 요청이 둘 다 통과한다. DB가 막게 한다.
-- 재전송도 배포를 IN_PROGRESS 로 되돌리므로 같은 인덱스가 지킨다.
-- 커리큘럼 ID가 없는 옛 배포(V10 전)는 NULL 끼리 같다고 보지 않아 걸리지 않는다.
-- 이미 진행 중인 배포가 둘 이상 겹쳐 있으면 이 마이그레이션이 실패한다. 그때는 한쪽을 끝내고(FAILED) 다시 돌린다.
CREATE UNIQUE INDEX uk_deployment_in_progress
    ON deployment (curriculum_id, target_id)
    WHERE deployment_status = 'IN_PROGRESS';
