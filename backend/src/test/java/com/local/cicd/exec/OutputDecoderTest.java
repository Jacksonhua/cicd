package com.local.cicd.exec;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class OutputDecoderTest {

    private static final Charset GBK = Charset.forName("GBK");

    @Test
    void decodesUtf8LinesAsIs() {
        byte[] bytes = "'mvn.cmd' 不是内部或外部命令".getBytes(StandardCharsets.UTF_8);

        assertThat(OutputDecoder.decode(bytes)).contains("不是内部或外部命令");
    }

    @Test
    void fallsBackToGbkWhenBytesAreNotUtf8() {
        String message = "'mvn.cmd' 不是内部或外部命令，也不是可运行的程序";
        byte[] gbk = message.getBytes(GBK);

        // 严格 UTF-8 解码会失败，必须回退到本地编码，而不是产出替换字符
        assertThat(OutputDecoder.decode(gbk, 0, gbk.length, GBK)).isEqualTo(message);
    }

    @Test
    void asciiLinesAreUnaffected() {
        byte[] bytes = "git version 2.45.2.windows.1".getBytes(StandardCharsets.US_ASCII);

        assertThat(OutputDecoder.decode(bytes)).isEqualTo("git version 2.45.2.windows.1");
    }

    @Test
    void fallbackCharsetIsResolvedFromSystem() {
        assertThat(OutputDecoder.fallbackCharset()).isNotNull();
    }

    @Test
    void decodesGbkOutputFromRealProcess(@TempDir Path dir) throws Exception {
        Assumptions.assumeTrue(OutputDecoder.fallbackCharset().equals(GBK),
            "本地编码不是 GBK，跳过");

        String java = Path.of(System.getProperty("java.home"), "bin",
            Platform.isWindows() ? "java.exe" : "java").toString();
        List<String> lines = new ArrayList<>();

        new ProcessCommandRunner().run(CommandSpec.of(dir, java,
            "-cp", System.getProperty("java.class.path"), GbkPrinter.class.getName()), lines::add);

        assertThat(String.join("\n", lines)).contains("不是内部或外部命令");
    }
}
