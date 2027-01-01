package or.sopt.houme.detection.domain;

/**
 * 생성 이미지 한 장에 대한 가구 감지 작업의 상태.
 */
public enum DetectionStatus {
    /** 감지 진행 중. 점유(claim)한 순간부터 이 상태다. */
    RUNNING,
    /** 감지 완료, 가구가 1개 이상 있다. */
    DONE,
    /** 감지 완료, 가구를 찾지 못했다. */
    EMPTY,
    /** 감지 실패. 사유는 failureReason 에 남긴다. */
    FAILED
}
