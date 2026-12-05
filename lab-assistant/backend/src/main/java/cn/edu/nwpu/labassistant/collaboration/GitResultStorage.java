package cn.edu.nwpu.labassistant.collaboration;

import cn.edu.nwpu.labassistant.booking.BookingException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 先写本机，再在配置了私有仓库时提交并推送。推送失败不抹掉本机文件，调用方仍能记下 LOCAL。
 * 远程地址只接受 GitHub。测试可以额外允许一个本机绝对路径，用来代替真正的 GitHub。
 */
public final class GitResultStorage implements ResultStorage {

    private static final String README = """
            # 实验记录

            这是实验室助手的实验记录工作副本。每条预约一个文件夹。
            方案、结果说明和后来补上的分析都放在这里。
            配置了私有 GitHub 之后，确认记录会 push；另一边 pull 后看到同一份。
            不要把访问令牌写进这些文件，也不要把仓库设成公开。
            """;

    private final LocalResultStorage local;
    private final String remote;
    private final String branch;
    private final boolean allowLocalRemote;

    public GitResultStorage(String directory, String remote, String branch) {
        this(directory, remote, branch, false);
    }

    GitResultStorage(String directory, String remote, String branch, boolean allowLocalRemote) {
        this.local = new LocalResultStorage(directory);
        this.remote = remote == null ? "" : remote.trim();
        this.branch = branch == null || branch.isBlank() ? "main" : branch.trim();
        this.allowLocalRemote = allowLocalRemote;
        if (!this.branch.matches("[A-Za-z0-9._-]{1,40}")) {
            throw new BookingException("INVALID_ARGUMENT", "实验记录分支名不合法");
        }
        if (!this.remote.isBlank()) {
            checkRemote();
        }
    }

    @Override
    public synchronized Stored write(String reservationNo, String resultNo, String text) {
        Stored stored = local.write(reservationNo, resultNo, text);
        if (remote.isBlank()) {
            return stored;
        }
        String detail = publish("记录 " + resultNo);
        if (detail.startsWith("已推送")) {
            return new Stored("GIT", stored.objectKey(), detail);
        }
        return new Stored("LOCAL", stored.objectKey(), detail);
    }

    @Override
    public synchronized List<StoredFile> list(String reservationNo) {
        List<StoredFile> files = local.list(reservationNo);
        if (remote.isBlank()) {
            return files;
        }
        List<StoredFile> marked = new ArrayList<>();
        for (StoredFile file : files) {
            marked.add(file.withKind("GIT"));
        }
        return marked;
    }

    @Override
    public synchronized SyncStatus pull() {
        if (remote.isBlank()) {
            return local.pull();
        }
        try {
            ensure();
            Outcome pulled = git(30, "pull", "--ff-only", "origin", branch);
            if (pulled.code != 0) {
                return new SyncStatus("LOCAL", "没有同步成功：" + clip(pulled.output));
            }
            return new SyncStatus("GIT", "已从私有仓库更新本机记录");
        } catch (RuntimeException ex) {
            return new SyncStatus("LOCAL", "没有同步成功：" + clip(ex.getMessage()));
        }
    }

    private String publish(String message) {
        try {
            ensure();
            Outcome added = git(20, "add", "--", ".");
            if (added.code != 0) {
                return "推送失败：" + clip(added.output);
            }
            Outcome quiet = git(15, "diff", "--cached", "--quiet");
            if (quiet.code == 1) {
                String subject = message.replace('\r', ' ').replace('\n', ' ').trim();
                if (subject.length() > 80) {
                    subject = subject.substring(0, 80);
                }
                Outcome committed = git(20,
                        "-c", "user.name=lab-assistant",
                        "-c", "user.email=records@lab.local",
                        "-c", "commit.gpgsign=false",
                        "commit", "-m", subject);
                if (committed.code != 0) {
                    return "推送失败：" + clip(committed.output);
                }
            } else if (quiet.code != 0) {
                return "推送失败：" + clip(quiet.output);
            }
            Outcome pushed = git(30, "push", "-u", "origin", branch);
            if (pushed.code != 0) {
                return "推送失败：" + clip(pushed.output);
            }
            return "已推送到私有仓库";
        } catch (RuntimeException ex) {
            return "推送失败：" + clip(ex.getMessage());
        }
    }

    private void ensure() {
        Path root = local.root();
        try {
            Files.createDirectories(root);
            if (!Files.isDirectory(root.resolve(".git"))) {
                Outcome init = git(20, "init", "-b", branch);
                if (init.code != 0) {
                    throw new BookingException("RESULT_STORE_FAILED", "实验记录仓库没有初始化：" + clip(init.output));
                }
            }
            Path readme = root.resolve("README.md");
            if (!Files.exists(readme)) {
                Files.writeString(readme, README, StandardCharsets.UTF_8);
            }
            Outcome url = git(15, "remote", "get-url", "origin");
            if (url.code != 0) {
                Outcome added = git(15, "remote", "add", "origin", remote);
                if (added.code != 0) {
                    throw new BookingException("RESULT_STORE_FAILED", "私有仓库地址没有加上：" + clip(added.output));
                }
            } else if (!remote.equals(url.output.trim())) {
                Outcome updated = git(15, "remote", "set-url", "origin", remote);
                if (updated.code != 0) {
                    throw new BookingException("RESULT_STORE_FAILED", "私有仓库地址没有更新：" + clip(updated.output));
                }
            }
        } catch (IOException ex) {
            throw new BookingException("RESULT_STORE_FAILED", "实验记录目录不可用");
        }
    }

    private void checkRemote() {
        if (remote.matches("https://github\\.com/[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+(\\.git)?")) {
            return;
        }
        if (remote.matches("git@github\\.com:[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+(\\.git)?")) {
            return;
        }
        if (allowLocalRemote && localPath()) {
            return;
        }
        throw new BookingException("INVALID_ARGUMENT", "私有仓库只接受 https://github.com/用户/仓库.git 或 git@github.com:用户/仓库.git，不要把令牌写进地址");
    }

    private boolean localPath() {
        try {
            Path path = Path.of(remote);
            return path.isAbsolute() && !remote.contains("..");
        } catch (InvalidPathException ex) {
            return false;
        }
    }

    private Outcome git(int seconds, String... args) {
        List<String> command = new ArrayList<>();
        command.add("git");
        command.addAll(List.of(args));
        Path log;
        try {
            log = Files.createTempFile("lab-git-", ".log");
        } catch (IOException ex) {
            throw new BookingException("RESULT_STORE_FAILED", "找不到 git 输出位置");
        }
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.directory(local.root().toFile());
        builder.redirectErrorStream(true);
        builder.redirectOutput(log.toFile());
        builder.environment().put("GIT_TERMINAL_PROMPT", "0");
        builder.environment().put("GCM_INTERACTIVE", "Never");
        builder.environment().put("GIT_MERGE_AUTOEDIT", "no");
        try {
            Process process = builder.start();
            boolean finished = process.waitFor(seconds, TimeUnit.SECONDS);
            String output = Files.readString(log, StandardCharsets.UTF_8);
            if (!finished) {
                process.destroyForcibly();
                return new Outcome(124, "git 超时");
            }
            return new Outcome(process.exitValue(), output);
        } catch (IOException ex) {
            throw new BookingException("RESULT_STORE_FAILED", "本机没有可用的 git");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BookingException("RESULT_STORE_FAILED", "git 被打断");
        } finally {
            try {
                Files.deleteIfExists(log);
            } catch (IOException ignored) {
                // 临时日志删不掉不影响记录本身。
            }
        }
    }

    private static String clip(String text) {
        if (text == null) {
            return "";
        }
        String cleaned = text
                .replaceAll("ghp_[A-Za-z0-9]+", "[token]")
                .replaceAll("github_pat_[A-Za-z0-9_]+", "[token]")
                .replaceAll("sk-[A-Za-z0-9]+", "[token]")
                .replaceAll("\\s+", " ")
                .trim();
        if (cleaned.length() > 180) {
            return cleaned.substring(0, 180);
        }
        return cleaned;
    }

    private record Outcome(int code, String output) {
    }
}
