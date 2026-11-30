package com.brunosong.deployment.system.deployment.service.exception;

import com.brunosong.deployment.system.domain.exception.DomainException;

/** 다른 배포와 부딪혀서 요청을 받을 수 없다. 예: 더 최근 배포가 있는데 옛 배포를 재전송하려 한다(규칙 B) */
public class DeploymentConflictException extends DomainException {

    public DeploymentConflictException(String message) {
        super(message);
    }
}
