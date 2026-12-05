package cn.edu.nwpu.labassistant.collaboration;

import java.util.List;

/**
 * 实验记录的写入口。本机目录始终留一份。配了私有 GitHub 时，同一份会推上去。
 * 原始大文件以后可以换 {@link ObjectResultStorage}，确认流程和表不用改。
 */
public interface ResultStorage {

    Stored write(String reservationNo, String resultNo, String text);

    List<StoredFile> list(String reservationNo);

    SyncStatus pull();

    record Stored(String storageKind, String objectKey, String detail) {
        public Stored(String storageKind, String objectKey) {
            this(storageKind, objectKey, "");
        }
    }

    record StoredFile(String stem, String title, String text, String storageKind, String objectKey) {
        public StoredFile withKind(String kind) {
            return new StoredFile(stem, title, text, kind, objectKey);
        }
    }

    record SyncStatus(String storageKind, String detail) {
    }
}
