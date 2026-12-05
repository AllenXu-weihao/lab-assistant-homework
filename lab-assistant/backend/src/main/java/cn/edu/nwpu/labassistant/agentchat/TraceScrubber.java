package cn.edu.nwpu.labassistant.agentchat;

final class TraceScrubber {

    private TraceScrubber() {
    }

    static String scrub(String raw) {
        if (raw == null) {
            return null;
        }
        String cleaned = raw;
        String key = System.getenv("OPENAI_COMPAT_API_KEY");
        if (key != null && !key.isBlank()) {
            cleaned = cleaned.replace(key, "***");
        }
        cleaned = cleaned.replaceAll("(?i)sk-[A-Za-z0-9_\\-]{8,}", "***");
        cleaned = cleaned.replaceAll("(?i)(api[_-]?key|token|secret|password|authorization)\\s*[:=]\\s*\\S+", "$1=***");
        cleaned = cleaned.replaceAll("(?i)bearer\\s+[A-Za-z0-9\\-._~+/]+=*", "bearer ***");
        return cleaned;
    }

    static String clip(String raw, int max) {
        String scrubbed = scrub(raw);
        if (scrubbed == null) {
            return null;
        }
        if (scrubbed.length() <= max) {
            return scrubbed;
        }
        return scrubbed.substring(0, max);
    }
}
