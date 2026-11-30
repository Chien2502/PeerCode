package vn.peercode.workspace;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;
import vn.peercode.domain.model.RelativeProjectPath;

/** Immutable session scope policy. This deliberately supports only simple, documented ignore rules. */
public final class ProjectFilePolicy {
    private static final List<String> BUILT_IN_EXCLUDED_PREFIXES = List.of(
            ".git", ".peercode", "target", "bin", "build", "dist", "node_modules", ".idea", ".vscode");
    private static final List<String> BUILT_IN_EXCLUDED_FILE_NAMES = List.of(
            ".env", ".peercodeignore", "credentials.json", "application-secrets.yml");
    private final List<Pattern> patterns;

    private ProjectFilePolicy(List<Pattern> patterns) {
        this.patterns = List.copyOf(patterns);
    }

    public static ProjectFilePolicy load(Path projectRoot) throws IOException {
        List<Pattern> patterns = new ArrayList<>();
        Path ignoreFile = projectRoot.resolve(".peercodeignore");
        if (Files.isRegularFile(ignoreFile)) {
            for (String rawLine : Files.readAllLines(ignoreFile)) {
                String line = (rawLine.startsWith("\uFEFF") ? rawLine.substring(1) : rawLine).trim();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                if (line.startsWith("!")) {
                    throw new IOException("Negated patterns are not supported in .peercodeignore: " + line);
                }
                patterns.add(toPortableGlob(line));
            }
        }
        return new ProjectFilePolicy(patterns);
    }

    public boolean includes(RelativeProjectPath path) {
        Objects.requireNonNull(path, "path must not be null");
        List<String> segments = List.of(path.value().split("/"));
        if (segments.stream().anyMatch(segment -> BUILT_IN_EXCLUDED_PREFIXES.contains(segment.toLowerCase(Locale.ROOT)))) {
            return false;
        }
        String filename = segments.getLast().toLowerCase(Locale.ROOT);
        if (BUILT_IN_EXCLUDED_FILE_NAMES.contains(filename)
                || filename.startsWith(".env.")
                || filename.endsWith(".pem") || filename.endsWith(".key")) {
            return false;
        }
        return patterns.stream().noneMatch(pattern -> pattern.matcher(path.value()).matches());
    }

    /** Used before descending into a directory, including ignored build and state trees. */
    public boolean includesDirectory(RelativeProjectPath directory) {
        return includes(new RelativeProjectPath(directory.value() + "/__peercode_probe__"));
    }

    public String fingerprint() {
        String canonical = String.join(",", BUILT_IN_EXCLUDED_PREFIXES) + String.join(",", BUILT_IN_EXCLUDED_FILE_NAMES)
                + patterns.stream().map(Pattern::pattern).sorted().toList();
        return vn.peercode.sync.WorkspaceEngine.hash(canonical.getBytes(java.nio.charset.StandardCharsets.UTF_8)).value();
    }

    private static Pattern toPortableGlob(String ignoreLine) throws IOException {
        String pattern = ignoreLine.replace('\\', '/');
        if (pattern.startsWith("/")) {
            pattern = pattern.substring(1);
        }
        if (pattern.endsWith("/")) {
            pattern += "**";
        }
        StringBuilder expression = new StringBuilder("^");
        for (int index = 0; index < pattern.length(); index++) {
            char character = pattern.charAt(index);
            if (character == '*') {
                boolean doubleStar = index + 1 < pattern.length() && pattern.charAt(index + 1) == '*';
                expression.append(doubleStar ? ".*" : "[^/]*");
                if (doubleStar) {
                    index++;
                }
            } else if (character == '?') {
                expression.append("[^/]");
            } else {
                expression.append(Pattern.quote(String.valueOf(character)));
            }
        }
        expression.append('$');
        try {
            return Pattern.compile(expression.toString());
        } catch (RuntimeException exception) {
            throw new IOException("Invalid .peercodeignore rule: " + ignoreLine, exception);
        }
    }
}
