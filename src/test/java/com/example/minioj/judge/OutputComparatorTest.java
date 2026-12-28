package com.example.minioj.judge;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OutputComparatorTest {

    @Test
    void ignoresTrailingNewline() {
        assertThat(OutputComparator.matches("3\n", "3")).isTrue();
    }

    @Test
    void treatsEmptyAndBlankLinesAsEqual() {
        assertThat(OutputComparator.matches("", "\n\n")).isTrue();
    }

    @Test
    void normalizesWindowsAndClassicMacLineEndings() {
        assertThat(OutputComparator.matches("1 2\n3\n", "1 2\r\n3\r\n")).isTrue();
        assertThat(OutputComparator.matches("a\nb", "a\rb")).isTrue();
    }

    @Test
    void ignoresTrailingSpacesAndTabs() {
        assertThat(OutputComparator.matches("a\nb", "a  \nb\t")).isTrue();
    }

    @Test
    void preservesLeadingSpaces() {
        assertThat(OutputComparator.matches("a", " a")).isFalse();
    }

    @Test
    void preservesInternalBlankLines() {
        assertThat(OutputComparator.matches("a\n\nb", "a\nb")).isFalse();
    }

    @Test
    void ignoresTrailingBlankLines() {
        assertThat(OutputComparator.matches("a", "a\n\n\n")).isTrue();
    }

    @Test
    void equalAndDifferentOutputs() {
        assertThat(OutputComparator.matches("a", "a")).isTrue();
        assertThat(OutputComparator.matches("a", "b")).isFalse();
    }

    @Test
    void nullTreatedAsEmpty() {
        assertThat(OutputComparator.matches(null, "")).isTrue();
        assertThat(OutputComparator.matches(null, "\n")).isTrue();
        assertThat(OutputComparator.matches("", null)).isTrue();
        assertThat(OutputComparator.matches(null, null)).isTrue();
        assertThat(OutputComparator.matches(null, "x")).isFalse();
    }
}
