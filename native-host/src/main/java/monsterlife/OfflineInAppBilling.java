package monsterlife;

import java.net.UnknownHostException;
import java.time.Duration;
import java.util.Objects;

/** Offline implementation of the observed IAB item-catalog request boundary. */
public final class OfflineInAppBilling {
    private final GuestEventLoop loop;
    private final GuestNetworkPolicy network;
    public OfflineInAppBilling(GuestEventLoop loop,GuestNetworkPolicy network){
        this.loop=Objects.requireNonNull(loop);this.network=Objects.requireNonNull(network);
    }
    public int itemCount(){
        if(network.transportAvailable())throw new UnsupportedOperationException("Online catalog unavailable");
        return 0;
    }
    /** Original getData(op=1) returns the same Bundle and starts an async catalog worker. */
    public GuestBundle getData(GuestBundle request){
        return getData(request,ignored->{});
    }
    public GuestBundle getData(GuestBundle request,java.util.function.Consumer<GuestBundle> completed){
        Objects.requireNonNull(request);
        GuestBundle snapshot=request.copy();
        int operation=request.getInt("O",-1);
        if(operation!=1||request.getString("LIST")==null)
            throw new UnsupportedOperationException("Unverified IAB operation shape: "+request.diagnosticShape());
        loop.submit("iab.catalog.list",()->{
            if(!network.transportAvailable())throw new UnknownHostException("IAB catalog unavailable under isolated offline profile");
            throw new UnsupportedOperationException("Online IAB transport is not implemented");
        },Duration.ofSeconds(10),outcome->{
            StartupTrace.record("iab_catalog_lookup","operation","LIST","transport",network.mode(),
                "available",false,"success",outcome.succeeded(),"error_type",
                outcome.error()==null?null:outcome.error().getClass().getSimpleName(),
                "bundle_mutated",false,"entitlement_created",false);
            if(outcome.error() instanceof UnknownHostException || outcome.timedOut())
                completed.accept(snapshot);
        });
        return request;
    }
}
