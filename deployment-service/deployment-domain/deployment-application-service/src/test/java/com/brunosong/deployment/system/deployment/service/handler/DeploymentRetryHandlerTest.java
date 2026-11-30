package com.brunosong.deployment.system.deployment.service.handler;

import com.brunosong.deployment.system.deployment.service.entity.Deployment;
import com.brunosong.deployment.system.deployment.service.exception.DeploymentConflictException;
import com.brunosong.deployment.system.deployment.service.mapper.DeploymentDataMapper;
import com.brunosong.deployment.system.deployment.service.outbox.model.DeploymentEventPayload;
import com.brunosong.deployment.system.deployment.service.outbox.scheduler.DeploymentOutboxHelper;
import com.brunosong.deployment.system.deployment.service.ports.output.repository.ChunkPayloadRepository;
import com.brunosong.deployment.system.deployment.service.ports.output.repository.DeploymentRepository;
import com.brunosong.deployment.system.deployment.service.valueobject.*;
import com.brunosong.deployment.system.domain.valueobject.DeploymentStatus;
import com.brunosong.deployment.system.domain.valueobject.TargetId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class DeploymentRetryHandlerTest {

    private final DeploymentRepository deploymentRepository = mock(DeploymentRepository.class);
    private final ChunkPayloadRepository chunkPayloadRepository = mock(ChunkPayloadRepository.class);
    private final DeploymentOutboxHelper outboxHelper = mock(DeploymentOutboxHelper.class);
    // 매퍼는 진짜를 쓴다. 아웃박스 페이로드에 시도 번호가 실제로 어떻게 실리는지 본다
    private final DeploymentRetryHandler handler = new DeploymentRetryHandler(
            deploymentRepository, chunkPayloadRepository, outboxHelper, new DeploymentDataMapper());

    @Test
    @DisplayName("뼈대가 실패한 배포를 재전송하면 뼈대를 시도 2로 아웃박스에 넣는다")
    void retryPutsFailedSkeletonWithNextAttempt() {
        // 확인하는 것: 재전송의 핵심인 "시도 번호 +1" 이 아웃박스 행까지 실린다.
        //             결과가 늦게 와도 이 번호로 옛 시도의 실패를 걸러 낸다(retry.md 5장)

        // 준비: 뼈대가 응답 기한에 걸려 실패한 배포. 더 최근 배포는 없고 내용은 남아 있다
        Deployment deployment = failedOnSkeleton();
        when(deploymentRepository.findNewestNewerId(deployment)).thenReturn(Optional.empty());
        when(chunkPayloadRepository.exists(deployment.getId().getValue())).thenReturn(true);

        // 실행
        handler.retry(deployment.getId().getValue());

        // 확인: 아웃박스에 뼈대(0번) 하나만, 시도 2로 들어갔다. 과목은 뼈대가 반영된 뒤에 나간다(불변식 3)
        ArgumentCaptor<DeploymentEventPayload> payloads = ArgumentCaptor.forClass(DeploymentEventPayload.class);
        verify(outboxHelper).saveDeploymentOutboxMessage(payloads.capture());
        assertThat(payloads.getValue().getChunkOffset()).isEqualTo(0);
        assertThat(payloads.getValue().getAttempt()).isEqualTo(2);
        // 배포는 다시 진행 중이 되어 저장된다
        assertThat(deployment.getDeploymentStatus()).isEqualTo(DeploymentStatus.IN_PROGRESS);
        verify(deploymentRepository).save(deployment);
    }

    @Test
    @DisplayName("같은 커리큘럼 × 대상에 더 최근 배포가 있으면 재전송을 거절하고 아무것도 저장하지 않는다(규칙 B)")
    void rejectsRetryWhenNewerDeploymentExists() {
        // 확인하는 것: 옛 배포가 새 배포의 내용을 덮어쓰지 않게 막는다.
        //             도메인은 다른 배포를 모르므로 이 확인은 핸들러에만 있다

        // 준비: 실패한 배포. 그 뒤에 같은 커리큘럼을 같은 대상에 다시 배포했다
        Deployment deployment = failedOnSkeleton();
        UUID newer = UUID.randomUUID();
        when(deploymentRepository.findNewestNewerId(deployment)).thenReturn(Optional.of(newer));

        // 실행 + 확인: 409 로 이어지는 충돌 예외. 화면이 최근 배포로 가는 링크를 보이도록 그 ID 를 담는다
        assertThatThrownBy(() -> handler.retry(deployment.getId().getValue()))
                .isInstanceOf(DeploymentConflictException.class)
                .extracting("conflictingDeploymentId").isEqualTo(newer);

        // 확인: 상태도 아웃박스도 저장하지 않았다. 도메인이 바꾼 상태는 메모리에만 있다가 버려진다
        verify(deploymentRepository, never()).save(any());
        verify(outboxHelper, never()).saveDeploymentOutboxMessage(any());
    }

    /** 뼈대 1 + 과목 2. 뼈대가 응답 기한에 걸려 FAILED, 배포도 FAILED. 저장소가 이 배포를 돌려준다 */
    private Deployment failedOnSkeleton() {
        Deployment deployment = Deployment.create(new SourceId("CUR01"), new SourceConfigId(1L), "CUR01",
                new TargetId(1L), TransType.MESSAGING, SourceType.CURRICULUM, DbType.MONGO, 3);
        Instant sentAt = Instant.now().minus(Duration.ofMinutes(11));
        deployment.accept(2, sentAt);
        deployment.expireOverdue(Instant.now(), Duration.ofMinutes(10));
        when(deploymentRepository.findById(deployment.getId().getValue())).thenReturn(Optional.of(deployment));
        return deployment;
    }
}
