package com.airtrace.stream;

import io.swagger.v3.oas.annotations.Operation;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/v1")
public class StreamController {
    private final SseHub hub;
    public StreamController(SseHub hub) { this.hub=hub; }
    @GetMapping(value="/stream",produces=MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary="SSE实时通知；断线重连后需REST刷新，不提供历史补发")
    public SseEmitter stream(@RequestParam(required=false) String stationId) { return hub.subscribe(stationId); }
}
