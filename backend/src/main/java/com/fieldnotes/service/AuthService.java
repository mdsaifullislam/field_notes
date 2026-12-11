package com.fieldnotes.service;

import com.fieldnotes.config.JwtTokenProvider;
import com.fieldnotes.dto.AuthRequest;
import com.fieldnotes.dto.AuthResponse;
import com.fieldnotes.dto.RegisterRequest;
import com.fieldnotes.dto.UserDto;
import com.fieldnotes.model.User;
import com.fieldnotes.repository.UserRepository;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuthenticationManager authenticationManager;
    private final JwtTokenProvider tokenProvider;
    private final LoginAttemptService loginAttemptService;

    public AuthService(UserRepository userRepository,
                       PasswordEncoder passwordEncoder,
                       AuthenticationManager authenticationManager,
                       JwtTokenProvider tokenProvider,
                       LoginAttemptService loginAttemptService) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.authenticationManager = authenticationManager;
        this.tokenProvider = tokenProvider;
        this.loginAttemptService = loginAttemptService;
    }

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        PasswordPolicy.validate(request.getPassword(), request.getUsername(), request.getEmail());
        // One generic message: don't reveal whether the username or the
        // email is the one already registered (account enumeration).
        if (userRepository.existsByUsername(request.getUsername())
                || userRepository.existsByEmail(request.getEmail())) {
            throw new IllegalArgumentException("Unable to register with the provided details");
        }

        User user = new User(
                request.getUsername(),
                request.getEmail(),
                passwordEncoder.encode(request.getPassword()),
                request.getFullName()
        );

        user = userRepository.save(user);

        String token = tokenProvider.generateToken(user.getUsername());
        UserDto userDto = toUserDto(user);
        return new AuthResponse(token, userDto);
    }

    public AuthResponse login(AuthRequest request) {
        return login(request, null);
    }

    public AuthResponse login(AuthRequest request, String clientIp) {
        loginAttemptService.checkAllowed(request.getUsername(), clientIp);
        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(request.getUsername(), request.getPassword())
            );
        } catch (AuthenticationException ex) {
            loginAttemptService.recordFailure(request.getUsername(), clientIp);
            throw ex;
        }
        loginAttemptService.recordSuccess(request.getUsername());

        String username = authentication.getName();
        User user = userRepository.findByUsername(username)
                .or(() -> userRepository.findByEmail(username))
                .orElseThrow(() -> new IllegalArgumentException("User not found"));

        String token = tokenProvider.generateToken(user.getUsername());
        return new AuthResponse(token, toUserDto(user));
    }

    @Transactional(readOnly = true)
    public User getCurrentUser(String username) {
        return userRepository.findByUsername(username)
                .or(() -> userRepository.findByEmail(username))
                .orElseThrow(() -> new IllegalArgumentException("User not found"));
    }

    public UserDto toUserDto(User user) {
        return new UserDto(
                user.getId(),
                user.getUsername(),
                user.getEmail(),
                user.getFullName(),
                user.getCreatedAt()
        );
    }
}

