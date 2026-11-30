package monsterlife;

/** Isolated guest namespace: no routes and no Android local resolver service. */
public final class GuestNetworkPolicy {
    private static final GuestNetworkPolicy ISOLATED=new GuestNetworkPolicy();
    private GuestNetworkPolicy(){}
    public static GuestNetworkPolicy isolatedOffline(){return ISOLATED;}
    public String mode(){return "isolated_offline_network_without_name_service";}
    public boolean wifiEnabled(){return false;}
    public boolean activeNetworkConnected(){return false;}
    public boolean nameServiceAvailable(){return false;}
    public boolean transportAvailable(){return false;}
    public int networkOnlineCode(){return activeNetworkConnected()?1:0;}
    public int socketError(int domain,int type,int protocol){
        if(domain!=1&&domain!=2&&domain!=10)return 97; // EAFNOSUPPORT
        int base=type&15;
        if((type&~(15|0x800|0x80000))!=0)return 22;
        if(base!=1&&base!=2)return 94; // ESOCKTNOSUPPORT
        if(domain==1)return protocol==0?0:93;
        return protocol==0||base==1&&protocol==6||base==2&&protocol==17?0:93;
    }
    public int connectError(int domain,boolean abstractUnix){
        if(domain==1)return abstractUnix?111:2; // absent abstract endpoint / pathname
        if(domain==2||domain==10)return 101; // ENETUNREACH: no guest route
        return 97;
    }
}
