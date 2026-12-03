package com.binaq.composition_layer.controller;


import com.binaq.composition_layer.dtos.ExecuteCodePayload;
import com.binaq.composition_layer.dtos.ExecuteCodeResultDto;
import com.binaq.proto.common.v1.RequestContext;
import com.binaq.proto.playground.v1.CodeRunnerServiceGrpc;
import com.binaq.proto.playground.v1.ExecuteCodeRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.UUID;

import static com.binaq.composition_layer.utils.CompositeLayerUtils.buildContext;

@RestController
@RequestMapping("/api/v1/playground")
public class PlaygroundController {

    private final CodeRunnerServiceGrpc.CodeRunnerServiceBlockingStub codeRunnerStub;

    public PlaygroundController(CodeRunnerServiceGrpc.CodeRunnerServiceBlockingStub codeRunnerStub) {
        this.codeRunnerStub = codeRunnerStub;
    }

    @PostMapping("/execute")
    public Mono<ResponseEntity<ExecuteCodeResultDto>> executeCode(@AuthenticationPrincipal Jwt jwt, @RequestBody ExecuteCodePayload body) {

        RequestContext ctx = buildContext(jwt);

        return Mono.fromCallable(() -> {
            var resp = codeRunnerStub.executeCode(ExecuteCodeRequest.newBuilder()
                    .setCtx(ctx)
                    .setLanguage(body.language() != null ? body.language() : "python")
                    .setSourceCode(body.sourceCode() != null ? body.sourceCode() : "")
                    .setStdin(body.stdin() != null ? body.stdin() : "")
                    .build());

            return ResponseEntity.ok(new ExecuteCodeResultDto(
                    resp.getStdout(),
                    resp.getStderr(),
                    resp.getExitCode(),
                    resp.getExecutionTimeMs(),
                    resp.getTimedOut()
            ));
        }).subscribeOn(Schedulers.boundedElastic());
    }
}

