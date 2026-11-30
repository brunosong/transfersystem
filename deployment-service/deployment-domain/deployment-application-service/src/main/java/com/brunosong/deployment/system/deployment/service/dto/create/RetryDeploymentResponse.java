package com.brunosong.deployment.system.deployment.service.dto.create;

import java.util.UUID;

/** 재전송을 접수한 결과. 이번에 다시 보내는 청크 수를 돌려준다. 반영은 비동기로 진행된다 */
public record RetryDeploymentResponse(UUID deploymentId, int resentChunkCount) {
}
