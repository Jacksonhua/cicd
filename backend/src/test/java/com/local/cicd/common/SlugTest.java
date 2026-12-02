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
    void appendsSuffix() {
        assertThat(Slug.withSuffix("demo", 1)).isEqualTo("demo");
        assertThat(Slug.withSuffix("demo", 2)).isEqualTo("demo-2");
    }
}
