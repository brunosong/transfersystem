package com.brunosong.deployment.system.deployment.service.exception;

import com.brunosong.deployment.system.domain.exception.DomainException;

import java.util.UUID;

/**
 * 다른 배포와 부딪혀서 요청을 받을 수 없다. 예: 더 최근 배포가 있는데 옛 배포를 재전송하려 한다(규칙 B).
 * 부딪힌 배포를 알면 그 ID를 함께 담는다. 화면이 그 배포로 가는 링크를 보여 준다(화면 설계 5장 서버의 거절)
 */
public class DeploymentConflictException extends DomainException {

    /** 부딪힌 배포. 모르면 null 이다(동시에 들어와 DB 인덱스가 막은 경우) */
    private final UUID conflictingDeploymentId;

    public DeploymentConflictException(String message) {
        this(message, null);
    }

    public DeploymentConflictException(String message, UUID conflictingDeploymentId) {
        super(message);
        this.conflictingDeploymentId = conflictingDeploymentId;
    }

    public UUID getConflictingDeploymentId() {
        return conflictingDeploymentId;
    }
}
