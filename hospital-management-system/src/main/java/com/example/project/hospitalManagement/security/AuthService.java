package com.example.project.hospitalManagement.security;

import com.example.project.hospitalManagement.dto.LoginRequestDto;
import com.example.project.hospitalManagement.dto.LoginResponseDto;
import com.example.project.hospitalManagement.dto.SignupResponseDto;
import com.example.project.hospitalManagement.entity.User;
import com.example.project.hospitalManagement.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final AuthenticationManager authenticationManager;
    private final UserRepository userRepository;
    private final AuthUtil authUtil;

    public LoginResponseDto login(LoginRequestDto loginRequestDto){

        Authentication authentication = authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(loginRequestDto.getUsername(),loginRequestDto.getPassword())
        );

        User user = (User) authentication.getPrincipal();

        String token = authUtil.generateAccessToken(user);
        return new LoginResponseDto(token, user.getId());
    }




    public SignupResponseDto signup(LoginRequestDto signupRequestDto){
        User user = userRepository.findByUsername(signupRequestDto.getUsername()).orElse(null);

        if(user != null) throw new IllegalArgumentException("User Already exist");

        user = userRepository.save(User.builder().username
                (signupRequestDto.getUsername())
                .password(signupRequestDto.getPassword())
                .build());

        return new SignupResponseDto(user.getId(), user.getUsername());

    }
}
