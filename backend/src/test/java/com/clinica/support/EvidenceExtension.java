package com.clinica.support;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.TestWatcher;

/**
 * Appends one line per test to target/test-evidence.csv for the paper (docs/SECURITY_SPEC.md 12): commit,
 * environment, test, result, tester and date. The input and the expected result are in the test's source,
 * named by the test method.
 */
public class EvidenceExtension implements TestWatcher {

    private static final Path FILE = Path.of("target", "test-evidence.csv");
    private static final String COMMIT = git();
    private static final String ENVIRONMENT = "java " + System.getProperty("java.version") + "; "
            + System.getProperty("os.name") + "; MySQL via CLINICA_TEST_DB_URL";

    @Override
    public void testSuccessful(ExtensionContext context) {
        write(context, "PASS", "");
    }

    @Override
    public void testFailed(ExtensionContext context, Throwable cause) {
        write(context, "FAIL", String.valueOf(cause.getMessage()));
    }

    @Override
    public void testAborted(ExtensionContext context, Throwable cause) {
        write(context, "ABORTED", String.valueOf(cause.getMessage()));
    }

    private static synchronized void write(ExtensionContext context, String result, String detail) {
        try {
            Files.createDirectories(FILE.getParent());
            if (Files.notExists(FILE)) {
                Files.writeString(FILE, "date,commit,environment,test,result,tester,detail\n", StandardCharsets.UTF_8);
            }
            String test = context.getRequiredTestClass().getSimpleName() + "." + context.getDisplayName();
            String line = String.join(",", Instant.now().toString(), COMMIT, csv(ENVIRONMENT), csv(test), result,
                    csv(System.getProperty("user.name")), csv(detail)) + "\n";
            Files.writeString(FILE, line, StandardCharsets.UTF_8, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new IllegalStateException("Could not write the test evidence", e);
        }
    }

    private static String csv(String value) {
        String flat = Optional.ofNullable(value).orElse("").replace("\r", " ").replace("\n", " ");
        return "\"" + flat.replace("\"", "\"\"") + "\"";
    }

    private static String git() {
        try {
            Process p = new ProcessBuilder("git", "rev-parse", "--short", "HEAD").redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            return p.waitFor() == 0 && !out.isEmpty() ? out : "unknown";
        } catch (IOException | InterruptedException e) {
            return "unknown";
        }
    }
}
