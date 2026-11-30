package vn.peercode.session;
import java.io.*;
import java.net.*;
import java.util.*;
import javax.net.ssl.*;
import vn.peercode.transfer.*;
public final class CoordinatorClient {
    private final SSLContext tls;
    private final InetSocketAddress endpoint;
    private volatile String session;
    private final int connectTimeout,readTimeout;
    public CoordinatorClient(PeerIdentity self,InetSocketAddress endpoint,TlsPeerIdentity pin)throws IOException {
        this(self,endpoint,pin,5000,15000);
    }
    public CoordinatorClient(PeerIdentity self,InetSocketAddress endpoint,TlsPeerIdentity pin,int connectTimeout,int readTimeout)throws IOException {
        this.tls=TlsContexts.mutualClient(self,pin);this.endpoint=endpoint;
        this.connectTimeout=connectTimeout;this.readTimeout=readTimeout;
    }
    public Map<String,String> call(String action,Map<String,String> fields)throws IOException {
        if (session == null && !action.equals("INFO")) call("INFO",Map.of());
        Map<String,String> request=new LinkedHashMap<>(fields);request.put("action",action);
        if (session != null) request.put("session",session);
        try(SSLSocket socket=(SSLSocket)tls.getSocketFactory().createSocket()){
            socket.connect(endpoint,connectTimeout);socket.setSoTimeout(readTimeout);socket.setEnabledProtocols(new String[]{"TLSv1.3"});
            socket.startHandshake();MetadataWire.send(socket.getOutputStream(),request);
            Map<String,String> response=MetadataWire.receive(socket.getInputStream());
            if (action.equals("INFO") && "OK".equals(response.get("status"))) session=response.get("session");
            return response;
        }
    }
}
