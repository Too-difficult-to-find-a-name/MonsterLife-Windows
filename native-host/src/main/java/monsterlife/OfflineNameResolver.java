package monsterlife;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Objects;

/** Name service for an isolated guest network with no configured DNS service.
 * This deliberately does not consult Windows DNS or send network traffic.
 */
public final class OfflineNameResolver {
    private final GuestNetworkPolicy policy;
    public OfflineNameResolver(){this(GuestNetworkPolicy.isolatedOffline());}
    public OfflineNameResolver(GuestNetworkPolicy policy){this.policy=Objects.requireNonNull(policy);}
    public GuestNetworkPolicy networkPolicy(){return policy;}
    public InetAddress[] resolveHost(String hostname)throws UnknownHostException {
        Objects.requireNonNull(hostname,"hostname");
        if(hostname.isBlank())throw new IllegalArgumentException("A hostname is required");
        if(policy.nameServiceAvailable())throw new UnsupportedOperationException("Online guest name service is not implemented");
        throw new UnknownHostException("No name service configured in the isolated offline guest network: "+hostname);
    }
}
