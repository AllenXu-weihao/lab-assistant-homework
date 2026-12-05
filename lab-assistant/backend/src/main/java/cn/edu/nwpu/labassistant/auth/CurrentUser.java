package cn.edu.nwpu.labassistant.auth;

public record CurrentUser(long id, String username, String role, String trainingStatus) {
}
