package cn.edu.nwpu.labassistant.collaboration;

import cn.edu.nwpu.labassistant.booking.BookingException;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GitResultStorageTest {

    @Test
    void rejectsRemoteThatIsNotGithub() {
        assertThrows(BookingException.class, () ->
                new GitResultStorage(Path.of("target", "not-used").toString(), "https://example.com/a/b.git", "main"));
    }

    @Test
    void blankRemoteWritesLocalFileWithoutGit() throws Exception {
        Path dir = Files.createTempDirectory("lab-records-local");
        GitResultStorage store = new GitResultStorage(dir.toString(), " ", "main");
        ResultStorage.Stored stored = store.write("RSV20261208000005", "RST20261208000005", "方波沿");
        assertEquals("LOCAL", stored.storageKind());
        assertEquals("RSV20261208000005/RST20261208000005.md", stored.objectKey());
        assertTrue(Files.exists(dir.resolve("RSV20261208000005").resolve("RST20261208000005.md")));
        assertFalse(Files.exists(dir.resolve(".git")));
    }

    @Test
    void pushAndPullBetweenTwoCopies() throws Exception {
        Assumptions.assumeTrue(gitAvailable());
        Path root = Files.createTempDirectory("lab-records-git");
        Path bare = root.resolve("bare.git");
        Path work = root.resolve("work");
        Path other = root.resolve("other");
        git(root, "init", "--bare", "-b", "main", bare.toString());

        GitResultStorage store = new GitResultStorage(work.toString(), bare.toString(), "main", true);
        ResultStorage.Stored stored = store.write("RSV20261208000005", "RST20261208000005", "# 波形\n\n方波沿");
        assertEquals("GIT", stored.storageKind());

        git(root, "clone", bare.toString(), other.toString());
        Path note = other.resolve("RSV20261208000005").resolve("analysis.md");
        Files.writeString(note, "# 分析\n\n上升沿 12ns\n", StandardCharsets.UTF_8);
        git(other, "add", "--", ".");
        git(other, "-c", "user.name=lab-assistant", "-c", "user.email=records@lab.local",
                "-c", "commit.gpgsign=false", "commit", "-m", "analysis");
        git(other, "push", "origin", "main");

        ResultStorage.SyncStatus status = store.pull();
        assertEquals("GIT", status.storageKind());
        assertTrue(store.list("RSV20261208000005").stream().anyMatch(file -> "analysis".equals(file.stem())));
        assertTrue(Files.exists(work.resolve("RSV20261208000005").resolve("analysis.md")));
    }

    static boolean gitAvailable() {
        try {
            Process process = new ProcessBuilder("git", "--version").start();
            return process.waitFor(10, TimeUnit.SECONDS) && process.exitValue() == 0;
        } catch (Exception ex) {
            return false;
        }
    }

    private static void git(Path dir, String... args) throws Exception {
        Path log = Files.createTempFile("lab-git-test-", ".log");
        ProcessBuilder builder = new ProcessBuilder();
        builder.command(prepend(args));
        builder.directory(dir.toFile());
        builder.redirectErrorStream(true);
        builder.redirectOutput(log.toFile());
        Process process = builder.start();
        boolean finished = process.waitFor(30, TimeUnit.SECONDS);
        String output = Files.readString(log, StandardCharsets.UTF_8);
        Files.deleteIfExists(log);
        if (!finished || process.exitValue() != 0) {
            throw new AssertionError(output);
        }
    }

    private static java.util.List<String> prepend(String... args) {
        java.util.List<String> command = new java.util.ArrayList<>();
        command.add("git");
        command.addAll(java.util.List.of(args));
        return command;
    }
}
