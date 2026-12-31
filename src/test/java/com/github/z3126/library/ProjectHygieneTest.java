package com.github.z3126.library;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 构建、容器与仓库卫生的静态守卫：这些文件不参与运行，但直接决定默认部署是否安全。
 */
class ProjectHygieneTest {

    private static String read(String path) throws Exception {
        return Files.readString(Path.of(path), StandardCharsets.UTF_8);
    }

    @Test
    void licenseAndEditorConfigAreCommitted() throws Exception {
        assertThat(Files.exists(Path.of("LICENSE"))).as("仓库根目录必须有 LICENSE").isTrue();
        assertThat(read("LICENSE")).as("LICENSE 应为 MIT 文本").contains("MIT License");
        assertThat(Files.exists(Path.of(".editorconfig"))).as("仓库根目录必须有 .editorconfig").isTrue();
        assertThat(read(".editorconfig")).contains("root = true").contains("end_of_line = lf")
                .contains("insert_final_newline = true").contains("trim_trailing_whitespace = true");
    }

    @Test
    void demoDataIsDisabledByDefaultAndEnabledOnlyByTests() throws Exception {
        assertThat(read("src/main/resources/application.yml"))
                .contains("enabled: ${DEMO_DATA_ENABLED:false}");
        assertThat(read("src/test/resources/application-test.yml"))
                .contains("demo-data:").contains("enabled: true");
        assertThat(read("src/main/resources/application-mysql.yml")).contains("enabled: ${DEMO_DATA_ENABLED:false}");
        assertThat(read("src/main/resources/application-mariadb.yml")).contains("enabled: ${DEMO_DATA_ENABLED:false}");
    }

    @Test
    void dockerfileDoesNotBakeDatabasePasswordsOrDefaultCredentials() throws Exception {
        String dockerfile = read("Dockerfile");
        assertThat(dockerfile).doesNotContain("DB_PASSWORD=\"\"").doesNotContain("DB_PASSWORD=''")
                .doesNotContain("DB_PASSWORD=sa");
    }

    @Test
    void defaultDatabaseProfilesRequireTlsAndLocalPlaintextNeedsASeparateProfile() throws Exception {
        String mysql = read("src/main/resources/application-mysql.yml");
        String mariadb = read("src/main/resources/application-mariadb.yml");
        assertThat(mysql).doesNotContain("useSSL=false").contains("sslMode=VERIFY_IDENTITY");
        assertThat(mariadb).contains("sslMode=verify-full");
        assertThat(Files.exists(Path.of("src/main/resources/application-mysql-local.yml"))).isTrue();
        assertThat(Files.exists(Path.of("src/main/resources/application-mariadb-local.yml"))).isTrue();
        assertThat(read("src/main/resources/application-mysql-local.yml")).contains("sslMode=DISABLED");
        assertThat(read("src/main/resources/application-mariadb-local.yml")).contains("sslMode=disable");
    }

    @Test
    void buildDeclaresEnforcerAndDependencyCheckWithoutAttachWorkaround() throws Exception {
        String pom = read("pom.xml");
        assertThat(pom).contains("maven-enforcer-plugin").contains("dependency-check-maven");
        assertThat(pom).doesNotContain("jdk.attach.allowAttachSelf=true");
    }
}
