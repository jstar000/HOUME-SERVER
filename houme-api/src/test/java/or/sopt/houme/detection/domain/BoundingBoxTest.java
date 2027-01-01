package or.sopt.houme.detection.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("상자 좌표 검증")
class BoundingBoxTest {

    @Test
    @DisplayName("0~1000 범위 안의 좌표로 상자를 만든다")
    void createsBoxWithinRange() {
        assertThat(BoundingBox.of(0, 100, 1000, 500))
                .contains(new BoundingBox(0, 100, 1000, 500));
    }

    @ParameterizedTest(name = "[{index}] yMin={0}, xMin={1}, yMax={2}, xMax={3}")
    @CsvSource({
            "-1, -1, -1, -1",     // 모델이 위치를 못 잡았을 때 돌려준 값
            "0, 0, 1001, 500",    // 범위 초과
            "-5, 0, 500, 500",    // 음수
            "600, 100, 400, 500", // 위아래가 뒤집힘
            "100, 700, 500, 300", // 좌우가 뒤집힘
            "300, 100, 300, 500", // 높이가 0
            "100, 400, 500, 400"  // 너비가 0
    })
    @DisplayName("범위를 벗어나거나 넓이가 없는 좌표는 상자로 만들지 않는다")
    void rejectsInvalidCoordinates(int yMin, int xMin, int yMax, int xMax) {
        assertThat(BoundingBox.of(yMin, xMin, yMax, xMax)).isEmpty();
        assertThat(BoundingBox.isValid(yMin, xMin, yMax, xMax)).isFalse();
    }

    @Test
    @DisplayName("유효하지 않은 좌표로 직접 생성하면 예외가 난다")
    void constructorRejectsInvalidCoordinates() {
        assertThatThrownBy(() -> new BoundingBox(600, 100, 400, 500))
                .isInstanceOf(IllegalStateException.class);
    }
}
