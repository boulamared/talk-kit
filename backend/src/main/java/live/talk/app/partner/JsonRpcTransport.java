package live.talk.app.partner;

import org.a2aproject.sdk.server.TransportMetadata;
import org.a2aproject.sdk.spec.TransportProtocol;

/** Tells the SDK which binding {@link PartnerEndpoint} serves. Found through META-INF/services. */
public class JsonRpcTransport implements TransportMetadata {
    @Override
    public String getTransportProtocol() {
        return TransportProtocol.JSONRPC.asString();
    }
}
