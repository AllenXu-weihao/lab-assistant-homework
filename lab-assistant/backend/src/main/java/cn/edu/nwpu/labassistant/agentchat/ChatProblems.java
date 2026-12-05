package cn.edu.nwpu.labassistant.agentchat;

public final class ChatProblems {

    private ChatProblems() {
    }

    public static final class BadChatRequestException extends RuntimeException {
        public BadChatRequestException(String message) {
            super(message);
        }
    }

    public static final class RateLimitedException extends RuntimeException {
        public RateLimitedException() {
            super("RATE_LIMITED");
        }
    }

    public static final class ChatUnavailableException extends RuntimeException {
        public ChatUnavailableException() {
            super("UNAVAILABLE");
        }
    }

    public static final class ToolLimitException extends RuntimeException {
        public ToolLimitException() {
            super("TOOL_LIMIT");
        }
    }
}
