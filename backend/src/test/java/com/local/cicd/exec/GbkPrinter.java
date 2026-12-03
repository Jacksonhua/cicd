package com.local.cicd.exec;

import java.io.OutputStream;
import java.nio.charset.Charset;

/** 测试用子进程：模拟中文 Windows 的 cmd.exe，按 GBK 往 stdout 写中文。 */
public final class GbkPrinter {

    public static void main(String[] args) throws Exception {
        OutputStream out = System.out;
        out.write("'mvn.cmd' 不是内部或外部命令".getBytes(Charset.forName("GBK")));
        out.flush();
    }
}
