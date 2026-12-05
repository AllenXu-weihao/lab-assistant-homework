package cn.edu.nwpu.labassistant.web;

import cn.edu.nwpu.labassistant.auth.AuthService;
import cn.edu.nwpu.labassistant.auth.CurrentUser;
import cn.edu.nwpu.labassistant.auth.CurrentUserHolder;
import cn.edu.nwpu.labassistant.auth.LoginResponse;
import cn.edu.nwpu.labassistant.auth.SessionFilter;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private static final String BAD_CREDENTIALS = "账号或密码错误";

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody(required = false) LoginRequest request) {
        LoginResponse session = request == null
                ? null
                : authService.login(request.username(), request.password());
        if (session == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(new ErrorBody("UNAUTHENTICATED", BAD_CREDENTIALS));
        }
        return ResponseEntity.ok(session);
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(HttpServletRequest request) {
        authService.logout(SessionFilter.bearerToken(request));
    }

    @GetMapping("/me")
    public ResponseEntity<?> me() {
        CurrentUser user = CurrentUserHolder.get();
        if (user == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(new ErrorBody("UNAUTHENTICATED", SessionFilter.NO_SESSION_MESSAGE));
        }
        return ResponseEntity.ok(user);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record LoginRequest(String username, String password) {
    }

    public record ErrorBody(String code, String message) {
    }
}
