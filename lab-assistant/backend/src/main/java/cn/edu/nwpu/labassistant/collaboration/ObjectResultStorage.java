package cn.edu.nwpu.labassistant.collaboration;

import cn.edu.nwpu.labassistant.booking.BookingException;

import java.util.List;

/**
 * 大文件对象存储的扩展点。键的形状已经定下，上传、签名 URL 和跨账号授权还没有接。
 * 现在的记录走本机目录加私有 GitHub，这个类先不挂到启动配置上。
 */
public final class ObjectResultStorage implements ResultStorage {

    private final String endpoint;
    private final String bucket;

    public ObjectResultStorage(String endpoint, String bucket) {
        this.endpoint = endpoint;
        this.bucket = bucket == null || bucket.isBlank() ? "lab-results" : bucket;
    }

    @Override
    public Stored write(String reservationNo, String resultNo, String text) {
        String key = bucket + "/" + reservationNo + "/" + resultNo + ".txt";
        throw new BookingException(
                "OBJECT_STORAGE_NOT_READY",
                "对象存储还没有接通上传。预留位置是 " + endpoint + " ，对象键是 " + key);
    }

    @Override
    public List<StoredFile> list(String reservationNo) {
        return List.of();
    }

    @Override
    public SyncStatus pull() {
        return new SyncStatus("LOCAL", "对象存储还没有接通，实验记录请用本机目录和私有 GitHub");
    }
}
