package com.copilot.pipeline;

import org.springframework.stereotype.Component;

import java.util.regex.Pattern;

/**
 * Matches Git branch names against glob patterns such as:
 * "main", "demo/*", "feature/**", "*".
 */
@Component
public class BranchPatternMatcher {

    public boolean matches(String pattern, String branch) {
        if (pattern == null || branch == null) {
            return false;
        }
        String trimmedPattern = pattern.trim();
        String trimmedBranch = branch.trim();
        if (trimmedPattern.equals(trimmedBranch)) {
            return true;
        }
        if (trimmedPattern.equals("*") || trimmedPattern.equals("**")) {
            return true;
        }

        StringBuilder regex = new StringBuilder("^");
        for (int i = 0; i < trimmedPattern.length(); i++) {
            char c = trimmedPattern.charAt(i);
            if (c == '*') {
                if (i + 1 < trimmedPattern.length() && trimmedPattern.charAt(i + 1) == '*') {
                    regex.append(".*");
                    i++;
                } else {
                    regex.append("[^/]*");
                }
            } else if (c == '?') {
                regex.append("[^/]");
            } else {
                regex.append(Pattern.quote(String.valueOf(c)));
            }
        }
        regex.append("$");
        return Pattern.matches(regex.toString(), trimmedBranch);
    }
}
