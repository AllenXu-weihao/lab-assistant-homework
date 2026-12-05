package cn.edu.nwpu.labassistant.knowledge;

public final class KnowledgeExceptions {

    private KnowledgeExceptions() {
    }

    public static final class Rejected extends RuntimeException {
        public Rejected(String message) {
            super(message);
        }
    }

    public static final class Unavailable extends RuntimeException {
        public Unavailable() {
            super("知识服务暂不可用");
        }
    }
}
