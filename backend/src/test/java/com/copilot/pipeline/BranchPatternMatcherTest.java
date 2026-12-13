package com.copilot.pipeline;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BranchPatternMatcherTest {

    private final BranchPatternMatcher matcher = new BranchPatternMatcher();

    @Test
    void matchesExactSingleStarAndDoubleStarGlobs() {
        assertThat(matcher.matches("main", "main")).isTrue();
        assertThat(matcher.matches("main", "develop")).isFalse();
        assertThat(matcher.matches("demo/*", "demo/fail-unit-test")).isTrue();
        assertThat(matcher.matches("demo/*", "demo/a/b")).isFalse();
        assertThat(matcher.matches("feature/**", "feature/auth/cookie-rotation")).isTrue();
        assertThat(matcher.matches("*", "any-branch")).isTrue();
    }
}
