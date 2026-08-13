package com.interviewagent.adapter.input;

import com.interviewagent.domain.LanguageHint;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ResumeInputHelpersTest {
    private final ResumeSanitizer sanitizer = new ResumeSanitizer();
    private final LanguageHintDetector languageDetector = new LanguageHintDetector();

    @Test
    void redactsLabelledIdentityPhoneEmailAndAddressWhilePreservingTechnicalEvidence() {
        String original = """
                姓名：测试候选人
                Name: Synthetic Candidate
                电话：+86 138-1234-5678
                备用号码 010-12345678
                邮箱 synthetic.candidate@example.com
                地址：北京市测试区测试路 1 号
                项目中使用 Java、Spring Boot 和 Redis 处理缓存一致性。
                """.strip();

        String sanitized = sanitizer.sanitize(original);

        assertThat(sanitized)
                .contains("姓名：" + ResumeSanitizer.NAME_MARKER)
                .contains("Name: " + ResumeSanitizer.NAME_MARKER)
                .contains("电话：" + ResumeSanitizer.PHONE_MARKER)
                .contains("备用号码 " + ResumeSanitizer.PHONE_MARKER)
                .contains("邮箱 " + ResumeSanitizer.EMAIL_MARKER)
                .contains("地址：" + ResumeSanitizer.ADDRESS_MARKER)
                .contains("Java、Spring Boot 和 Redis 处理缓存一致性")
                .doesNotContain("测试候选人", "Synthetic Candidate", "138-1234-5678",
                        "010-12345678", "synthetic.candidate@example.com", "北京市测试区测试路");
    }

    @Test
    void sanitizationIsDeterministicAndDoesNotTreatTechnicalUrlAsAnAddressLabel() {
        String original = "项目地址：https://example.invalid/repository\n手机：13900000000\n使用 MySQL 事务。";

        String first = sanitizer.sanitize(original);
        String second = sanitizer.sanitize(original);

        assertThat(first).isEqualTo(second)
                .contains("项目地址：https://example.invalid/repository")
                .contains("手机：" + ResumeSanitizer.PHONE_MARKER);
    }

    @Test
    void redactsExplicitJobAddressLabelsWithoutTreatingProjectAddressAsPii() {
        String original = "岗位地址：上海市测试路 2 号\n工作地址: Shenzhen Test Park\n"
                + "项目地址：https://example.invalid/repository";

        assertThat(sanitizer.sanitize(original))
                .contains("岗位地址：" + ResumeSanitizer.ADDRESS_MARKER)
                .contains("工作地址: " + ResumeSanitizer.ADDRESS_MARKER)
                .contains("项目地址：https://example.invalid/repository")
                .doesNotContain("上海市测试路 2 号", "Shenzhen Test Park");
    }

    @Test
    void conservativelyRedactsBareHeaderNameAndUnlabelledPostalAddress() {
        String chinese = "个人简历\n张三\n北京市海淀区中关村大街 1 号\nJava Spring Redis";
        String english = "John Smith\n100 Test Avenue\nBackend developer using Java";

        assertThat(sanitizer.sanitize(chinese))
                .contains(ResumeSanitizer.NAME_MARKER, ResumeSanitizer.ADDRESS_MARKER, "Java Spring Redis")
                .doesNotContain("张三", "北京市海淀区中关村大街 1 号");
        assertThat(sanitizer.sanitize(english))
                .contains(ResumeSanitizer.NAME_MARKER, ResumeSanitizer.ADDRESS_MARKER,
                        "Backend developer using Java")
                .doesNotContain("John Smith", "100 Test Avenue");
    }

    @Test
    void enforcesPlainTextContractLengthBeforeSanitization() {
        assertThat(sanitizer.sanitize("中".repeat(ResumeSanitizer.MAX_INPUT_LENGTH)))
                .hasSize(ResumeSanitizer.MAX_INPUT_LENGTH);
        assertThatThrownBy(() -> sanitizer.sanitize("中".repeat(ResumeSanitizer.MAX_INPUT_LENGTH + 1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("30000");
        assertThatThrownBy(() -> sanitizer.sanitize(" \r\n\t"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("blank");
    }

    static Stream<Arguments> languageFixtures() {
        return Stream.of(
                Arguments.of("fixtures/preparation/resumes/zh-with-internship.v1.txt", LanguageHint.ZH),
                Arguments.of("fixtures/preparation/resumes/en-no-internship.v1.txt", LanguageHint.EN),
                Arguments.of("fixtures/preparation/resumes/mixed-no-internship.v1.txt", LanguageHint.MIXED),
                Arguments.of("fixtures/preparation/resumes/no-technical-anchor.v1.txt", LanguageHint.ZH)
        );
    }

    @ParameterizedTest
    @MethodSource("languageFixtures")
    void detectsFrozenResumeFixtureLanguage(String path, LanguageHint expected) throws Exception {
        String fixture = Files.readString(Path.of(path));

        assertThat(languageDetector.detect(sanitizer.sanitize(fixture))).isEqualTo(expected);
    }

    @Test
    void redactionMarkersDoNotChangeLanguageClassification() {
        assertThat(languageDetector.detect("后端开发和缓存一致性 " + ResumeSanitizer.NAME_MARKER))
                .isEqualTo(LanguageHint.ZH);
        assertThat(languageDetector.detect("Backend development and cache consistency "
                + ResumeSanitizer.EMAIL_MARKER)).isEqualTo(LanguageHint.EN);
        assertThatThrownBy(() -> languageDetector.detect("12345 --"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("detectable");
    }
}
