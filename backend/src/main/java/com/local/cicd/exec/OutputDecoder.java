package com.local.cicd.exec;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * 子进程输出的解码器。
 *
 * <p>git、Maven（带 {@code -Dfile.encoding=UTF-8}）输出 UTF-8；中文 Windows 的
 * {@code cmd.exe} / {@code .cmd} 报错用 GBK。整条管道固定按 UTF-8 解码会把后者变成乱码，
 * 所以逐行尝试：先严格 UTF-8，解码失败再回退到系统本地编码（{@code native.encoding}，
 * 中文 Windows 是 GBK）。
 */
final class OutputDecoder {

    private OutputDecoder() {
    }

    static String decode(byte[] bytes) {
        return decode(bytes, 0, bytes.length, fallbackCharset());
    }

    static String decode(byte[] bytes, int offset, int length, Charset fallback) {
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            return decoder.decode(ByteBuffer.wrap(bytes, offset, length)).toString();
        } catch (CharacterCodingException e) {
            return new String(bytes, offset, length, fallback);
        }
    }

    /** {@code native.encoding} 优先，退回 {@code sun.jnu.encoding}，再退回默认字符集。 */
    static Charset fallbackCharset() {
        for (String property : new String[] {"native.encoding", "sun.jnu.encoding"}) {
            String name = System.getProperty(property);
            if (name == null || name.isBlank()) {
                continue;
            }
            try {
                return Charset.forName(name);
            } catch (RuntimeException ignored) {
                // 继续尝试下一个来源
            }
        }
        return Charset.defaultCharset();
    }
}
