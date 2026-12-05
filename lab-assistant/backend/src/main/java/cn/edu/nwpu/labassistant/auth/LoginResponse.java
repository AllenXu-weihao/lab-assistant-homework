package cn.edu.nwpu.labassistant.auth;

public record LoginResponse(String token, String username, String role, String trainingStatus) {
}
