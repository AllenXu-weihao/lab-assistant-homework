package cn.edu.nwpu.labassistant.collaboration;

import cn.edu.nwpu.labassistant.booking.BookingException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

public final class LocalResultStorage implements ResultStorage {

    private final Path root;

    public LocalResultStorage(String directory) {
        this.root = Path.of(directory == null || directory.isBlank() ? "data/results" : directory);
    }

    public Path root() {
        return root.toAbsolutePath().normalize();
    }

    @Override
    public Stored write(String reservationNo, String resultNo, String text) {
        String folder = safe(reservationNo);
        String stem = safe(resultNo);
        Path base = root();
        Path target = base.resolve(folder).resolve(stem + ".md").normalize();
        if (!target.startsWith(base)) {
            throw new BookingException("INVALID_ARGUMENT", "结果路径不合法");
        }
        try {
            Files.createDirectories(target.getParent());
            Files.writeString(target, text == null ? "" : text, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new BookingException("RESULT_STORE_FAILED", "实验结果没有写入本机目录");
        }
        return new Stored("LOCAL", folder + "/" + stem + ".md");
    }

    @Override
    public List<StoredFile> list(String reservationNo) {
        String folder = safe(reservationNo);
        Path dir = root().resolve(folder);
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        List<Path> files = new ArrayList<>();
        try (Stream<Path> stream = Files.list(dir)) {
            stream.filter(path -> readable(path.getFileName().toString())).forEach(files::add);
        } catch (IOException ex) {
            throw new BookingException("RESULT_STORE_FAILED", "实验记录目录读不出来");
        }
        files.sort(Comparator.comparing(path -> path.getFileName().toString()));
        List<StoredFile> rows = new ArrayList<>();
        for (Path path : files) {
            rows.add(readOne(folder, path));
        }
        return rows;
    }

    @Override
    public SyncStatus pull() {
        return new SyncStatus("LOCAL", "实验记录在本机 backend/data/results。要双方共用，把 LAB_RESULTS_GIT_REMOTE 设成一个私有 GitHub 仓库。");
    }

    private StoredFile readOne(String folder, Path path) {
        String name = path.getFileName().toString();
        String stem = name.substring(0, name.length() - 3);
        String raw;
        try {
            raw = Files.readString(path, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new BookingException("RESULT_STORE_FAILED", "实验记录文件读不出来");
        }
        if (raw.length() > 4000) {
            raw = raw.substring(0, 4000);
        }
        String title = stem;
        String body = raw.trim();
        if (body.startsWith("#")) {
            int newline = body.indexOf('\n');
            String first = newline < 0 ? body : body.substring(0, newline);
            String heading = first.replaceFirst("^#+\\s*", "").trim();
            if (!heading.isBlank()) {
                title = heading;
            }
            body = newline < 0 ? "" : body.substring(newline + 1).trim();
        }
        if (title.length() > 80) {
            title = title.substring(0, 80);
        }
        if (body.length() > 800) {
            body = body.substring(0, 800);
        }
        return new StoredFile(stem, title, body, "LOCAL", folder + "/" + name);
    }

    private static boolean readable(String name) {
        if (name == null || name.length() < 4 || name.length() > 80) {
            return false;
        }
        if (name.contains("..") || name.contains("/") || name.contains("\\")) {
            return false;
        }
        if (!name.toLowerCase().endsWith(".md") || "readme.md".equalsIgnoreCase(name)) {
            return false;
        }
        return !name.regionMatches(true, 0, "PLN", 0, 3);
    }

    private static String safe(String value) {
        if (value == null || !value.matches("[A-Za-z0-9]{4,40}")) {
            throw new BookingException("INVALID_ARGUMENT", "结果编号不合法");
        }
        return value;
    }
}
