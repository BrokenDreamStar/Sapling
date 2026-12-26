// Ported from fabric-carpet @9c1bec181eebae1cd8fbab3e1872bb6cd8139071 (MIT)
// https://github.com/gnembon/fabric-carpet (branch 26.1)
package org.leavesmc.leaves.bot;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import org.jspecify.annotations.Nullable;

import io.netty.channel.ChannelFutureListener;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketListener;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;

public class FakeClientConnection extends Connection
{
    private static final SocketAddress LOOPBACK_ADDRESS = new InetSocketAddress(InetAddress.getLoopbackAddress(), 0);

    public FakeClientConnection(PacketFlow p)
    {
        super(p);
        // compat with adventure-platform-fabric. This does NOT trigger other vanilla handlers for establishing a channel
        // also makes #isOpen return true, allowing enderpearls to teleport fake players
        this.channel = new EmbeddedChannel() {
            @Override
            protected SocketAddress localAddress0() {
                return LOOPBACK_ADDRESS;
            }

            @Override
            protected SocketAddress remoteAddress0() {
                return LOOPBACK_ADDRESS;
            }
        };
        // Sapling - expose non-null 127.0.0.1:0 remote address so Bukkit Player#getAddress(),
        // Player.Spigot#getRawAddress(), and Paper PlayerCommonConnection#getClientAddress() work cleanly for plugins
        this.address = LOOPBACK_ADDRESS;
    }

    @Override
    public String getLoggableAddress(boolean logIPs)
    {
        return "local";
    }

    @Override
    public void setReadOnly()
    {
    }
    
    @Override
    public void send(Packet<?> packet, @Nullable ChannelFutureListener channelFutureListener, boolean bl)
    {
    }

    @Override
    public void handleDisconnection()
    {
    }

    @Override
    public void setListenerForServerboundHandshake(PacketListener packetListener)
    {
    }

    @Override
    public <T extends PacketListener> void setupInboundProtocol(ProtocolInfo<T> protocolInfo, T packetListener)
    {
    }
}