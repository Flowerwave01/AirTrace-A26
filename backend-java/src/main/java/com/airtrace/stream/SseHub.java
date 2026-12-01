package com.airtrace.stream;

import com.airtrace.common.ApiException;
import com.airtrace.station.StationService;
import jakarta.annotation.PreDestroy;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

@Service
public class SseHub {
    private final StationService stations;
    private final Map<String,Client> clients=new ConcurrentHashMap<>();
    private final AtomicLong published=new AtomicLong(), sent=new AtomicLong(), dropped=new AtomicLong();
    private final AtomicLong ids=new AtomicLong();
    private record Client(String id,String station,SseEmitter emitter,ArrayBlockingQueue<LiveEvent> queue) { }
    public SseHub(StationService stations) { this.stations=stations; }

    public synchronized SseEmitter subscribe(String station) {
        if(station!=null && !stations.exists(station)) throw new ApiException(40401,HttpStatus.NOT_FOUND,"station not found");
        if(clients.size()>=64) throw new ApiException(50302,HttpStatus.SERVICE_UNAVAILABLE,"demo SSE connection limit reached");
        var emitter=new SseEmitter(0L);
        var client=new Client(UUID.randomUUID().toString(),station,emitter,new ArrayBlockingQueue<>(64));
        clients.put(client.id(),client);
        Runnable remove=() -> clients.remove(client.id(),client);
        emitter.onCompletion(remove); emitter.onTimeout(remove); emitter.onError(error -> remove.run());
        client.queue().add(new LiveEvent("stream.ready",station,Map.of("delivery","LIVE_ONLY",
                "refreshOnReconnect",true,"message","重新连接后通过REST刷新列表；不提供事件断点补发")));
        Thread.startVirtualThread(() -> pump(client));
        return emitter;
    }
    private void pump(Client client) {
        try {
            while(clients.get(client.id())==client) {
                LiveEvent event=client.queue().poll(15,TimeUnit.SECONDS);
                if(event==null) client.emitter().send(SseEmitter.event().comment("ping"));
                else { client.emitter().send(SseEmitter.event().id(Long.toString(ids.incrementAndGet()))
                        .name(event.name()).data(event.data())); sent.incrementAndGet(); }
            }
        } catch(Exception error) { clients.remove(client.id(),client); }
        finally { clients.remove(client.id(),client); client.emitter().complete(); }
    }
    @TransactionalEventListener(phase=TransactionPhase.AFTER_COMMIT,fallbackExecution=true)
    public void committed(LiveEvent event) {
        published.incrementAndGet();
        for(Client client:clients.values()) {
            if(client.station()!=null && !client.station().equals(event.stationId())) continue;
            if(!client.queue().offer(event)) {
                dropped.incrementAndGet(); clients.remove(client.id(),client); client.emitter().complete();
            }
        }
    }
    public Map<String,Object> status() { return Map.of("subscribers",clients.size(),"published",published.get(),
            "sent",sent.get(),"slowClientsDropped",dropped.get(),"delivery","LIVE_ONLY","heartbeatSeconds",15); }
    @PreDestroy public void close() {
        for(Client client:clients.values()) client.emitter().complete();
        clients.clear();
    }
}
