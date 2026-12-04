package bizatlas.v2.planning;

import bizatlas.contract.error.ValidationException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PlanningServiceTest {
    private static final String CONTAINER = "jdbc:mysql://mysql:3306/bizatlas_v2_planning_rehearsal";

    @Test
    void keepsHostReadingAndWritingOnLoopback() {
        assertDoesNotThrow(() -> PlanningService.validateDatabase(
                "jdbc:mysql://127.0.0.1:33337/bizatlas_v2_planning_demo", false, false));
        assertDoesNotThrow(() -> PlanningService.validateDatabase(
                "jdbc:mysql://127.0.0.1:33337/bizatlas_v2_planning_write_demo?connectionTimeZone=UTC", true, false));
        assertEquals(PlanningErrorCode.REPLAY_DATABASE_INVALID,
                assertThrows(ValidationException.class, () -> PlanningService.validateDatabase(CONTAINER, false, false)).error());
    }

    @Test
    void containerAllowsOnlyDedicatedSchemaAndFixedPrivateMysql() {
        assertDoesNotThrow(() -> PlanningService.validateDatabase(CONTAINER + "?connectionTimeZone=UTC", false, true));
        for (String forbidden : new String[]{
                "jdbc:mysql://mysql:3306/bizatlas",
                "jdbc:mysql://mysql:3307/bizatlas_v2_planning_demo",
                "jdbc:mysql://mysql.dev-infra:3306/bizatlas_v2_planning_demo",
                "jdbc:mysql://127.0.0.1:3306/bizatlas_v2_planning_demo",
                "jdbc:mysql://mysql:3306/bizatlas_v2_planning_demo?socketFactory=custom",
                "jdbc:mysql://mysql,untrusted:3306/bizatlas_v2_planning_demo"}) {
            assertEquals(PlanningErrorCode.REPLAY_DATABASE_INVALID,
                    assertThrows(ValidationException.class, () -> PlanningService.validateDatabase(forbidden, false, true)).error());
        }
    }

    @Test
    void containerNeverEnablesWriteReplay() {
        var writeSchema = "jdbc:mysql://mysql:3306/bizatlas_v2_planning_write_rehearsal";
        assertEquals(PlanningErrorCode.WRITE_DATABASE_INVALID,
                assertThrows(ValidationException.class, () -> PlanningService.validateDatabase(writeSchema, true, true)).error());
    }
}
