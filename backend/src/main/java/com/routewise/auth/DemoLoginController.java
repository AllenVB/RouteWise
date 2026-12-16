package com.routewise.auth;

import com.routewise.auth.AuthDtos.TokenResponse;
import com.routewise.common.error.ApiException;
import com.routewise.common.error.ErrorCode;
import com.routewise.user.Role;
import com.routewise.user.UserRepository;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/auth")
@Tag(name = "Kimlik")
public class DemoLoginController {

    private static final Logger log = LoggerFactory.getLogger(DemoLoginController.class);

    private final DemoLoginProperties props;
    private final UserRepository users;
    private final AuthService auth;

    public DemoLoginController(DemoLoginProperties props, UserRepository users, AuthService auth) {
        this.props = props;
        this.users = users;
        this.auth = auth;
    }

    @PostMapping("/demo")
    @SecurityRequirements
    @Transactional
    @Operation(summary = "Şifresiz demo girişi",
            description = "Yalnızca routewise.auth.demo-login.enabled açıkken firma hesabıyla oturum açar; "
                    + "kapalıyken 404 (giriş ekranı kullanılır).")
    public TokenResponse demo() {
        if (!props.enabled()) {
            throw ApiException.notFound("Demo girişi");
        }
        var user = users.findByEmailIgnoreCase(props.email())
                .filter(u -> u.getRole() == Role.COMPANY && u.isActive())
                .orElseThrow(() -> new ApiException(ErrorCode.INTERNAL_ERROR,
                        "Demo girişi için etkin firma hesabı yok: " + props.email()));
        log.info("demo girisi: {}", user.getEmail());
        return auth.issue(user);
    }
}
