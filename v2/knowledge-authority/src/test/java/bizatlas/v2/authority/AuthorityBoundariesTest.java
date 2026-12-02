package bizatlas.v2.authority;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.DeleteProvider;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.InsertProvider;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.SelectProvider;
import org.apache.ibatis.annotations.Update;
import org.apache.ibatis.annotations.UpdateProvider;
import org.junit.jupiter.api.Test;

/** 以实际已编译类约束核心领域依赖及 SQL 归属。 */
class AuthorityBoundariesTest {
    private static final String APPLICATION = "bizatlas.v2.authority.application..";
    private static final String DOMAIN = "bizatlas.v2.authority.domain..";
    private static final String INFRASTRUCTURE = "bizatlas.v2.authority.infrastructure..";
    private static final String INTERFACES = "bizatlas.v2.authority.interfaces..";
    private static final JavaClasses AUTHORITY = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS).importPackages("bizatlas.v2.authority");

    @Test
    void domainKeepsBusinessRulesIndependent() {
        noClasses().that().resideInAPackage(DOMAIN).should().dependOnClassesThat().resideInAnyPackage(
                APPLICATION, INFRASTRUCTURE, INTERFACES, "org.springframework..", "java.sql..",
                "org.apache.ibatis..", "org.apache.rocketmq..", "tools.jackson..").check(AUTHORITY);
    }

    @Test
    void businessUseCasesAndHttpAvoidPersistenceAdapters() {
        noClasses().that().resideInAPackage(APPLICATION).should().dependOnClassesThat()
                .resideInAnyPackage(INFRASTRUCTURE, INTERFACES, "org.apache.ibatis..", "java.sql..").check(AUTHORITY);
        noClasses().that().resideInAPackage(INTERFACES).should().dependOnClassesThat()
                .resideInAnyPackage(INFRASTRUCTURE, "org.apache.ibatis..", "java.sql..").check(AUTHORITY);
    }

    @Test
    void handWrittenSqlStaysInMapperXml() {
        noMethods().that().areDeclaredInClassesThat().resideInAPackage(INFRASTRUCTURE).should()
                .beAnnotatedWith(Select.class).orShould().beAnnotatedWith(Insert.class)
                .orShould().beAnnotatedWith(Update.class).orShould().beAnnotatedWith(Delete.class)
                .orShould().beAnnotatedWith(SelectProvider.class).orShould().beAnnotatedWith(InsertProvider.class)
                .orShould().beAnnotatedWith(UpdateProvider.class).orShould().beAnnotatedWith(DeleteProvider.class)
                .check(AUTHORITY);
    }
}
