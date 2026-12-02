package bizatlas.assistant;

import java.util.List;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import static bizatlas.assistant.BusinessAssistant.Kind.COMBINATION;
import static bizatlas.assistant.BusinessAssistant.Kind.TO_VERIFY;
import static org.assertj.core.api.Assertions.assertThat;

/** 计算由明确的业务输入决定，同值的其他事实、冲突值及不可用分母不能代替。 */
class BusinessCalculationsTest {
    private final List<BusinessCalculations.Evidence> evidence = List.of(new BusinessCalculations.Evidence("K2",
            new ObjectMapper().readTree("""
                    {"conditions":["同一班次。"],"facts":[
                        {"key":"used","label":"占用","templates":["占用{value}分钟"],"whole":true},
                        {"key":"available","label":"有效分钟","templates":["有效{value}分钟"],"whole":true}
                    ],"formulas":[
                        {"label":"负荷率","unit":"%","scale":2,"signals":["负荷率"],
                         "expression":{"op":"PERCENT","args":["used","available"]},"minimum":0,"maximum":100}
                    ]}
                    """)));

    @Test
    void calculatesOnlyTheFieldsNamedByThePublishedDefinition() {
        var answer = BusinessCalculations.calculate(evidence, "有效240分钟，维护90分钟，已占用150分钟。求负荷率。");
        assertThat(answer).singleElement().satisfies(finding -> {
            assertThat(finding.kind()).isEqualTo(COMBINATION);
            assertThat(finding.references()).containsExactly("K2");
            assertThat(finding.text()).contains("150 ÷ 240 = 62.5%");
        });
        assertThat(BusinessCalculations.calculate(evidence, "有效240分钟，维护150分钟。求负荷率。"))
                .singleElement().satisfies(finding -> {
                    assertThat(finding.kind()).isEqualTo(TO_VERIFY);
                    assertThat(finding.text()).contains("需明确占用");
                });
    }

    @Test
    void requiresConsistentInputAndCannotDivideByZero() {
        assertThat(BusinessCalculations.calculate(evidence, "占用60分钟另有占用90分钟，有效120分钟，求负荷率。"))
                .singleElement().satisfies(finding -> assertThat(finding.text()).contains("占用的多个取值"));
        assertThat(BusinessCalculations.calculate(evidence, "占用60分钟另报占用-5分钟，有效120分钟，求负荷率。"))
                .singleElement().satisfies(finding -> assertThat(finding.text()).contains("占用的数值范围或精度"));
        assertThat(BusinessCalculations.calculate(evidence, "占用60分钟，有效0分钟，求负荷率。"))
                .singleElement().satisfies(finding -> assertThat(finding.text()).contains("分母为零"));
        assertThat(BusinessCalculations.calculate(evidence, "占用90分钟，有效60分钟，求负荷率。"))
                .singleElement().satisfies(finding -> assertThat(finding.text()).contains("超出定义范围"));
        assertThat(BusinessCalculations.calculate(evidence, "有效60分钟，问班次何时结束。")).isEmpty();
    }

    @Test
    void appliesPublishedMultiplicationAndComparisonBeforeCheckingResultBounds() {
        var definition = new BusinessCalculations.Evidence("K3", new ObjectMapper().readTree("""
                {"facts":[
                    {"key":"issued","label":"领料","templates":["领料{value}件"],"whole":true},
                    {"key":"returned","label":"退料","templates":["退料{value}件"],"whole":true},
                    {"key":"rate","label":"单价","templates":["单价{value}元"],"whole":false}
                ],"formulas":[{"label":"材料成本","unit":"元","scale":2,"signals":["材料成本"],"minimum":0,
                    "lessThanOrEqual":[["returned","issued"]],"expression":{"op":"MULTIPLY","args":[
                        {"op":"SUBTRACT","args":["issued","returned"]},"rate"]}}]}
                """));
        assertThat(BusinessCalculations.calculate(List.of(definition), "领料9件、退料2件、单价1.35元。算材料成本。"))
                .singleElement().satisfies(finding -> {
                    assertThat(finding.kind()).isEqualTo(COMBINATION);
                    assertThat(finding.text()).contains("((9 − 2) × 1.35) = 9.45元");
                });
        assertThat(BusinessCalculations.calculate(List.of(definition), "领料2件、退料9件、单价0元。算材料成本。"))
                .singleElement().satisfies(finding -> {
                    assertThat(finding.kind()).isEqualTo(TO_VERIFY);
                    assertThat(finding.text()).contains("退料超过领料");
                });
    }
}
