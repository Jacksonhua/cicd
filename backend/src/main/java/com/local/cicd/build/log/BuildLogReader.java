package com.local.cicd.build.log;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

public final class BuildLogReader {

    private static final int MAX_CHUNK_BYTES = 64 * 1024;

    private BuildLogReader() {
    }

    public static Tail read(Path file, long offset) {
        if (file == null || !Files.isRegularFile(file)) {
            return new Tail(offset, List.of());
        }
        try {
            long size = Files.size(file);
            if (size <= offset) {
                return new Tail(offset, List.of());
            }
            int length = (int) Math.min(size - offset, MAX_CHUNK_BYTES);
            byte[] buffer = new byte[length];
            int read = 0;
            try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
                channel.position(offset);
                while (read < length) {
                    int count = channel.read(ByteBuffer.wrap(buffer, read, length - read));
                    if (count < 0) {
                        break;
                    }
                    read += count;
                }
            }
            int lastNewline = -1;
            for (int i = read - 1; i >= 0; i--) {
                if (buffer[i] == '\n') {
                    lastNewline = i;
                    break;
                }
            }
            if (lastNewline < 0) {
                return new Tail(offset, List.of());
            }
            String text = new String(buffer, 0, lastNewline, StandardCharsets.UTF_8);
            return new Tail(offset + lastNewline + 1, text.lines().toList());
        } catch (IOException e) {
            throw new BuildLogException("读取构建日志失败: " + file, e);
        }
    }

    public record Tail(long offset, List<String> lines) {
    }
}
