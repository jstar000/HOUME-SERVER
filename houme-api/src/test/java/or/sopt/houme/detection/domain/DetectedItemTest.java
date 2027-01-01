package or.sopt.houme.detection.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("감지된 가구 값 검증")
class DetectedItemTest {

    private static final BoundingBox BOX = new BoundingBox(400, 100, 900, 600);
    private static final List<Double> EMBEDDING = List.of(0.125, 0.75);

    @Test
    @DisplayName("이름의 앞뒤 공백을 떼고, 빈 유형은 없는 것으로 본다")
    void normalizesLabelAndBlankType() {
        Optional<DetectedItem> item = DetectedItem.of(0, "  베이지 패브릭 소파  ", "  ", BOX, 650, 350, EMBEDDING);

        assertThat(item).isPresent();
        assertThat(item.get().id()).isNull();
        assertThat(item.get().label()).isEqualTo("베이지 패브릭 소파");
        assertThat(item.get().furnitureType()).isNull();
    }

    @Test
    @DisplayName("이름이 컬럼 길이보다 길면 잘라서 만든다")
    void truncatesLongLabel() {
        Optional<DetectedItem> item = DetectedItem.of(0, "가".repeat(DetectedItem.LABEL_MAX_LENGTH + 50), "소파",
                BOX, 650, 350, EMBEDDING);

        assertThat(item).isPresent();
        assertThat(item.get().label()).hasSize(DetectedItem.LABEL_MAX_LENGTH);
    }

    @Test
    @DisplayName("이름이 없거나 공백뿐이면 만들지 않는다")
    void rejectsMissingLabel() {
        assertThat(DetectedItem.of(0, null, "소파", BOX, 650, 350, EMBEDDING)).isEmpty();
        assertThat(DetectedItem.of(0, "   ", "소파", BOX, 650, 350, EMBEDDING)).isEmpty();
    }

    @Test
    @DisplayName("상자가 없으면 만들지 않는다")
    void rejectsMissingBox() {
        assertThat(DetectedItem.of(0, "소파", "소파", null, 650, 350, EMBEDDING)).isEmpty();
    }

    @Test
    @DisplayName("핀 좌표가 0~1000 을 벗어나면 만들지 않는다")
    void rejectsDotOutOfRange() {
        assertThat(DetectedItem.of(0, "소파", "소파", BOX, -1, 350, EMBEDDING)).isEmpty();
        assertThat(DetectedItem.of(0, "소파", "소파", BOX, 650, 1001, EMBEDDING)).isEmpty();
    }

    @Test
    @DisplayName("임베딩이 없거나 비어 있거나 빈 값이 섞여 있으면 만들지 않는다")
    void rejectsMissingOrEmptyEmbedding() {
        List<Double> withNull = new ArrayList<>();
        withNull.add(0.5);
        withNull.add(null);

        assertThat(DetectedItem.of(0, "소파", "소파", BOX, 650, 350, null)).isEmpty();
        assertThat(DetectedItem.of(0, "소파", "소파", BOX, 650, 350, List.of())).isEmpty();
        assertThat(DetectedItem.of(0, "소파", "소파", BOX, 650, 350, withNull)).isEmpty();
    }

    @Test
    @DisplayName("임베딩에 NaN 이나 무한대가 섞여 있으면 만들지 않는다")
    void rejectsNonFiniteEmbedding() {
        assertThat(DetectedItem.of(0, "소파", "소파", BOX, 650, 350, List.of(0.5, Double.NaN))).isEmpty();
        assertThat(DetectedItem.of(0, "소파", "소파", BOX, 650, 350, List.of(0.5, Double.POSITIVE_INFINITY))).isEmpty();
    }

    @Test
    @DisplayName("유형이 컬럼 길이보다 길면 가구는 살리고 유형만 없는 것으로 본다")
    void dropsOnlyTooLongType() {
        String longType = "가".repeat(DetectedItem.FURNITURE_TYPE_MAX_LENGTH + 1);

        Optional<DetectedItem> item = DetectedItem.of(0, "소파", longType, BOX, 650, 350, EMBEDDING);

        assertThat(item).isPresent();
        assertThat(item.get().furnitureType()).isNull();
    }

    @Test
    @DisplayName("PostgreSQL 이 저장하지 못하는 NUL 문자는 이름과 유형에서 뺀다")
    void removesNulCharacters() {
        Optional<DetectedItem> item = DetectedItem.of(0, "베이지\0 소파", "소파\0", BOX, 650, 350, EMBEDDING);

        assertThat(item).isPresent();
        assertThat(item.get().label()).isEqualTo("베이지 소파");
        assertThat(item.get().furnitureType()).isEqualTo("소파");
        assertThat(DetectedItem.of(0, "\0", "소파", BOX, 650, 350, EMBEDDING)).isEmpty();
    }

    @Test
    @DisplayName("순번이 음수면 만들지 않는다")
    void rejectsNegativeIndex() {
        assertThat(DetectedItem.of(-1, "소파", "소파", BOX, 650, 350, EMBEDDING)).isEmpty();
    }

    @Test
    @DisplayName("유효하지 않은 값으로 직접 생성하면 예외가 난다")
    void constructorRejectsInvalidValues() {
        assertThatThrownBy(() -> new DetectedItem(null, 0, null, "소파", BOX, 650, 350, EMBEDDING))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new DetectedItem(null, 0, "소파", "소파", BOX, 650, 350, List.of()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("만든 뒤에 원본 임베딩 목록을 바꿔도 영향받지 않는다")
    void copiesEmbedding() {
        List<Double> source = new ArrayList<>(EMBEDDING);
        DetectedItem item = DetectedItem.of(0, "소파", "소파", BOX, 650, 350, source).orElseThrow();

        source.add(9.0);

        assertThat(item.cropEmbedding()).containsExactly(0.125, 0.75);
    }
}
