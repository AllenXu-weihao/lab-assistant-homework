package cn.edu.nwpu.labassistant.knowledge;

import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

public final class ObsidianNoteReader {

    private static final Pattern DOC_CODE = Pattern.compile("^DOC-[A-Z0-9-]{1,36}$");
    private static final Pattern VERSION = Pattern.compile("^v\\d+\\.\\d+$");
    private static final Pattern LAB_LIST = Pattern.compile("^[A-Z0-9-]+(?:,[A-Z0-9-]+)*$");
    private static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final DateTimeFormatter SECOND = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter MILLIS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");

    private ObsidianNoteReader() {
    }

    public static List<KnowledgeModels.ParsedNote> readAll(Path directory) {
        if (!Files.isDirectory(directory)) {
            throw new KnowledgeExceptions.Rejected("知识库目录不存在：" + directory);
        }
        List<Path> files = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(directory)) {
            for (Path path : stream) {
                if (!Files.isRegularFile(path)) {
                    continue;
                }
                String name = path.getFileName().toString();
                if (name.startsWith("_")) {
                    continue;
                }
                String lower = name.toLowerCase(Locale.ROOT);
                if (lower.endsWith(".md") || lower.endsWith(".txt")) {
                    files.add(path);
                }
            }
        } catch (IOException ex) {
            throw new KnowledgeExceptions.Rejected("无法读取知识库目录：" + directory);
        }
        files.sort(Comparator.comparing(path -> path.getFileName().toString()));

        List<KnowledgeModels.ParsedNote> notes = new ArrayList<>();
        for (Path file : files) {
            notes.add(read(file));
        }
        rejectDuplicateIdentities(notes);
        rejectMultiplePublished(notes);
        return List.copyOf(notes);
    }

    static KnowledgeModels.ParsedNote read(Path file) {
        String text = decode(file);
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
            text = text.substring(1);
        }
        text = text.replace("\r\n", "\n").replace('\r', '\n');
        String[] lines = text.split("\n", -1);
        if (lines.length == 0 || !lines[0].equals("---")) {
            throw new KnowledgeExceptions.Rejected(file + " 缺少 YAML 起始标记 ---");
        }
        int closing = -1;
        for (int i = 1; i < lines.length; i++) {
            if (lines[i].equals("---")) {
                closing = i;
                break;
            }
        }
        if (closing < 0) {
            throw new KnowledgeExceptions.Rejected(file + " 缺少 YAML 结束标记 ---");
        }

        Map<String, String> fields = new LinkedHashMap<>();
        for (int i = 1; i < closing; i++) {
            String line = lines[i];
            if (line.isBlank()) {
                continue;
            }
            int colon = line.indexOf(':');
            if (colon <= 0) {
                throw new KnowledgeExceptions.Rejected(file + " 的 YAML 无法解析：" + line);
            }
            String key = line.substring(0, colon).trim();
            String value = unquote(line.substring(colon + 1).trim());
            if (fields.containsKey(key)) {
                throw new KnowledgeExceptions.Rejected(file + " 的字段重复：" + key);
            }
            fields.put(key, value);
        }

        String docCode = required(file, fields, "文档编号");
        String title = required(file, fields, "标题");
        String version = required(file, fields, "版本号");
        String effective = required(file, fields, "生效时间");
        String labs = required(file, fields, "适用实验室");
        String status = required(file, fields, "发布状态");

        if (!DOC_CODE.matcher(docCode).matches()) {
            throw new KnowledgeExceptions.Rejected(file + " 的文档编号不合法：" + docCode);
        }
        if (title.codePointCount(0, title.length()) > 128) {
            throw new KnowledgeExceptions.Rejected(file + " 的标题超过 128 字");
        }
        if (!VERSION.matcher(version).matches() || version.length() > 16) {
            throw new KnowledgeExceptions.Rejected(file + " 的版本号不合法：" + version);
        }
        if (P1Chunker.chunkCode(docCode, version, 1).length() > 64) {
            throw new KnowledgeExceptions.Rejected(file + " 的分块编号超过 64 字符");
        }
        LocalDateTime effectiveAt = parseEffective(file, effective);
        String applicable = normalizeLabs(file, labs);
        if (!status.equals("DRAFT") && !status.equals("PUBLISHED") && !status.equals("DISABLED")) {
            throw new KnowledgeExceptions.Rejected(file + " 的发布状态不合法：" + status);
        }

        String body = String.join("\n", java.util.Arrays.copyOfRange(lines, closing + 1, lines.length));
        return new KnowledgeModels.ParsedNote(
                file.toString(), docCode, version, title, effectiveAt, applicable, status, body);
    }

    private static void rejectDuplicateIdentities(List<KnowledgeModels.ParsedNote> notes) {
        Map<String, String> seen = new LinkedHashMap<>();
        for (KnowledgeModels.ParsedNote note : notes) {
            String key = note.docCode() + "\0" + note.version();
            String previous = seen.putIfAbsent(key, note.path());
            if (previous != null) {
                throw new KnowledgeExceptions.Rejected(
                        "同一文档编号和版本出现在两个文件：" + previous + " 与 " + note.path());
            }
        }
    }

    private static void rejectMultiplePublished(List<KnowledgeModels.ParsedNote> notes) {
        Map<String, List<String>> published = new LinkedHashMap<>();
        for (KnowledgeModels.ParsedNote note : notes) {
            if ("PUBLISHED".equals(note.publishStatus())) {
                published.computeIfAbsent(note.docCode(), ignored -> new ArrayList<>()).add(note.path());
            }
        }
        for (Map.Entry<String, List<String>> entry : published.entrySet()) {
            if (entry.getValue().size() > 1) {
                throw new KnowledgeExceptions.Rejected(
                        "文档编号 " + entry.getKey() + " 有多个 PUBLISHED 版本："
                                + String.join(" 与 ", entry.getValue()));
            }
        }
    }

    private static String decode(Path file) {
        try {
            byte[] bytes = Files.readAllBytes(file);
            CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT);
            return decoder.decode(java.nio.ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException ex) {
            throw new KnowledgeExceptions.Rejected(file + " 不是 UTF-8 编码");
        } catch (IOException ex) {
            throw new KnowledgeExceptions.Rejected("无法读取文件：" + file);
        }
    }

    private static String required(Path file, Map<String, String> fields, String name) {
        String value = fields.get(name);
        if (value == null || value.isBlank()) {
            throw new KnowledgeExceptions.Rejected(file + " 缺少字段：" + name);
        }
        return value.trim();
    }

    private static String unquote(String value) {
        if (value.length() >= 2) {
            char first = value.charAt(0);
            char last = value.charAt(value.length() - 1);
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                return value.substring(1, value.length() - 1).trim();
            }
        }
        return value;
    }

    private static String normalizeLabs(Path file, String labs) {
        if ("ALL".equals(labs)) {
            return "ALL";
        }
        String[] tokens = labs.split(",");
        List<String> cleaned = new ArrayList<>();
        for (String token : tokens) {
            String item = token.trim();
            if (!item.isEmpty()) {
                cleaned.add(item);
            }
        }
        String joined = String.join(",", cleaned);
        if (!LAB_LIST.matcher(joined).matches()) {
            throw new KnowledgeExceptions.Rejected(file + " 的适用实验室不合法：" + labs);
        }
        return joined;
    }

    private static LocalDateTime parseEffective(Path file, String value) {
        try {
            if (value.matches("\\d{4}-\\d{2}-\\d{2}")) {
                return LocalDate.parse(value).atStartOfDay();
            }
            String normalized = value.replace('T', ' ');
            if (normalized.matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}")) {
                return LocalDateTime.parse(normalized, MINUTE);
            }
            if (normalized.matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}")) {
                return LocalDateTime.parse(normalized, SECOND);
            }
            if (normalized.matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d{1,3}")) {
                int dot = normalized.indexOf('.');
                String fraction = normalized.substring(dot + 1);
                String millis = ("000" + fraction).substring(fraction.length(), fraction.length() + 3);
                return LocalDateTime.parse(normalized.substring(0, dot + 1) + millis, MILLIS);
            }
        } catch (DateTimeParseException ex) {
            throw new KnowledgeExceptions.Rejected(file + " 的生效时间不合法：" + value);
        }
        throw new KnowledgeExceptions.Rejected(file + " 的生效时间不合法：" + value);
    }
}
