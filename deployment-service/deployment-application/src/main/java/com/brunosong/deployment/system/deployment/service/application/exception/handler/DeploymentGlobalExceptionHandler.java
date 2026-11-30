package com.brunosong.deployment.system.deployment.service.application.exception.handler;

import com.brunosong.deployment.system.application.handler.ErrorDTO;
import com.brunosong.deployment.system.application.handler.GlobalExceptionHandler;
import com.brunosong.deployment.system.deployment.service.exception.MaterialNotFoundException;
import com.brunosong.deployment.system.deployment.service.exception.DeploymentConflictException;
import com.brunosong.deployment.system.deployment.service.exception.DeploymentDomainException;
import com.brunosong.deployment.system.deployment.service.exception.DeploymentNotFoundException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@ControllerAdvice
public class DeploymentGlobalExceptionHandler extends GlobalExceptionHandler {

    @ResponseBody
    @ExceptionHandler(value = {MaterialNotFoundException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ErrorDTO handleException(MaterialNotFoundException materialNotFoundException) {
        log.error(materialNotFoundException.getMessage(), materialNotFoundException);
        return error(HttpStatus.BAD_REQUEST, materialNotFoundException.getMessage());
    }

    @ResponseBody
    @ExceptionHandler(value = {DeploymentNotFoundException.class})
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public ErrorDTO handleNotFound(DeploymentNotFoundException exception) {
        log.info(exception.getMessage());
        return error(HttpStatus.NOT_FOUND, exception.getMessage());
    }

    @ResponseBody
    @ExceptionHandler(value = {DeploymentDomainException.class})
    @ResponseStatus(HttpStatus.UNPROCESSABLE_ENTITY)
    public ErrorDTO handleDomain(DeploymentDomainException exception) {
        log.warn(exception.getMessage());
        return error(HttpStatus.UNPROCESSABLE_ENTITY, exception.getMessage());
    }

    /** 409 의 몸. 부딪힌 배포의 ID 가 있으면 화면이 그 배포로 가는 링크를 보여 준다 */
    public record ConflictErrorDTO(String code, String message, UUID deploymentId) {
    }

    @ResponseBody
    @ExceptionHandler(value = {DeploymentConflictException.class})
    @ResponseStatus(HttpStatus.CONFLICT)
    public ConflictErrorDTO handleConflict(DeploymentConflictException exception) {
        log.info(exception.getMessage());
        return new ConflictErrorDTO(HttpStatus.CONFLICT.getReasonPhrase(), exception.getMessage(),
                exception.getConflictingDeploymentId());
    }

    /**
     * 같은 배포를 다른 처리(늦게 온 결과, 기한 확인, 다른 재전송)가 먼저 고쳤다(낙관적 락).
     * 서버 오류가 아니라 겹친 것이라 409 로 알리고, 화면을 새로 보고 다시 하게 한다
     */
    @ResponseBody
    @ExceptionHandler(value = {OptimisticLockingFailureException.class})
    @ResponseStatus(HttpStatus.CONFLICT)
    public ErrorDTO handleOptimisticLock(OptimisticLockingFailureException exception) {
        log.info("같은 배포를 다른 처리가 먼저 고쳤다: {}", exception.getMessage());
        return error(HttpStatus.CONFLICT, "다른 처리와 겹쳤습니다. 화면을 새로 보고 다시 시도하세요");
    }

    @ResponseBody
    @ExceptionHandler(value = {MethodArgumentNotValidException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ErrorDTO handleInvalid(MethodArgumentNotValidException exception) {
        String message = exception.getBindingResult().getFieldErrors().stream()
                .map(e -> e.getField() + ": " + e.getDefaultMessage())
                .collect(Collectors.joining(", "));
        return error(HttpStatus.BAD_REQUEST, message);
    }

    @ResponseBody
    @ExceptionHandler(value = {MethodArgumentTypeMismatchException.class, HttpMessageNotReadableException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ErrorDTO handleBadRequest(Exception exception) {
        return error(HttpStatus.BAD_REQUEST, "Invalid request: " + exception.getMessage());
    }

    private static ErrorDTO error(HttpStatus status, String message) {
        return ErrorDTO.builder().code(status.getReasonPhrase()).message(message).build();
    }
}
