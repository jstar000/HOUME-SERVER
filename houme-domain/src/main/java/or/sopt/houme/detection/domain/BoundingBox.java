package or.sopt.houme.detection.domain;

import java.util.Optional;

/**
 * 이미지 안의 사각 영역. 이미지 크기와 무관하게 0~1000 으로 정규화한 정수 좌표를 쓴다
 * (Gemini 의 box_2d 와 같은 형식: yMin, xMin, yMax, xMax).
 */
public record BoundingBox(int yMin, int xMin, int yMax, int xMax) {

    public static final int MIN = 0;
    public static final int MAX = 1000;

    public BoundingBox {
        if (!isValid(yMin, xMin, yMax, xMax)) {
            throw new IllegalStateException(
                    "유효하지 않은 상자 좌표입니다. yMin=%d, xMin=%d, yMax=%d, xMax=%d".formatted(yMin, xMin, yMax, xMax));
        }
    }

    /**
     * 외부(모델 응답)에서 받은 좌표로 상자를 만든다. 범위를 벗어나거나 넓이가 없으면 빈 값을 돌려준다.
     */
    public static Optional<BoundingBox> of(int yMin, int xMin, int yMax, int xMax) {
        return isValid(yMin, xMin, yMax, xMax)
                ? Optional.of(new BoundingBox(yMin, xMin, yMax, xMax))
                : Optional.empty();
    }

    public static boolean isValid(int yMin, int xMin, int yMax, int xMax) {
        return inRange(yMin) && inRange(xMin) && inRange(yMax) && inRange(xMax)
                && yMin < yMax && xMin < xMax;
    }

    private static boolean inRange(int value) {
        return value >= MIN && value <= MAX;
    }
}
