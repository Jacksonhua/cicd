package com.local.cicd.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SlugTest {

    @Test
    void lowercasesAndReplacesSeparators() {
        assertThat(Slug.from("My Shop API")).isEqualTo("my-shop-api");
        assertThat(Slug.from("a__b..c")).isEqualTo("a-b-c");
        assertThat(Slug.from("  --Hello--  ")).isEqualTo("hello");
    }

    @Test
    void keepsChineseAndDigits() {
        assertThat(Slug.from("订单服务 v2")).isEqualTo("订单服务-v2");
    }

    @Test
    void fallsBackWhenEmpty() {
        assertThat(Slug.from("!!!")).isEqualTo("project");
    }

    @Test
    void truncatesTo64() {
        assertThat(Slug.from("x".repeat(100))).hasSize(64);
    }

    @Test
    void truncatesByCodePointNotUtf16Unit() {
        // U+10400 是增补平面字母（2 个 UTF-16 单元），按 code point 截断不能劈开代理对
        String result = Slug.from("\uD801\uDC00".repeat(100));

        assertThat(result.codePointCount(0, result.length())).isEqualTo(64);
        assertThat(result.length()).isEqualTo(128);
    }

    @Test
    void doesNotEndWithDashAfterTruncation() {
        assertThat(Slug.from("a".repeat(63) + "-b")).doesNotEndWith("-");
    }

    @Test
    void appendsSuffix() {
        assertThat(Slug.withSuffix("demo", 1)).isEqualTo("demo");
        assertThat(Slug.withSuffix("demo", 2)).isEqualTo("demo-2");
    }

    @Test
    void suffixKeepsTotalLengthWithin64() {
        String longSlug = "x".repeat(64);
        String result = Slug.withSuffix(longSlug, 1000);

        assertThat(result).hasSizeLessThanOrEqualTo(64);
        assertThat(result).endsWith("-1000");
    }
}
