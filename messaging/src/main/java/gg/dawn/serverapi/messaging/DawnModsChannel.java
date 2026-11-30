package gg.dawn.serverapi.messaging;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The {@code dawn:mods} channel: a server Dawn allowlists turns off client mods while the player stays connected
 * (Dawn on Fabric 1.21.5+), and the client turns them back on when the player leaves. Plain plugin messages, no
 * {@code feather:client} envelope. Register the channel both ways (on Bukkit, {@code registerIncomingPluginChannel}
 * and {@code registerOutgoingPluginChannel}), send {@link #query()} or {@link #disable}, and decode what the client
 * sends with {@link #read}. Clients ignore servers that aren't on the allowlist.
 */
public final class DawnModsChannel {
  public static final String CHANNEL = "dawn:mods";
  public static final int VERSION = 1;
  /** Refusal reason: the client doesn't have that mod. */
  public static final String ABSENT = "absent";
  /** Refusal reason: the mod was in the middle of another change. Send {@code disable} again a few seconds later. */
  public static final String CHANGED = "changed";
  public static final int MAX_IDS = 256;
  public static final int MAX_TEXT = 64;

  private static final byte QUERY = 0;
  private static final byte DISABLE = 1;
  private static final byte MODS = 0;
  private static final byte RESULT = 1;
  private static final Pattern MOD_ID = Pattern.compile("[a-z][a-z0-9_-]{1,63}");

  private DawnModsChannel() {
    throw new AssertionError();
  }

  /** Asks the client for its mod list; it answers with a {@link ModList}. */
  @NotNull
  public static byte[] query() {
    return header(QUERY).toByteArray();
  }

  /**
   * Sets the mods the client keeps off while connected: an empty list turns them all back on. The client answers
   * with a {@link Result} carrying {@code requestId}.
   *
   * @throws IllegalArgumentException for more than {@link #MAX_IDS} ids, or one that isn't a Fabric mod id
   */
  @NotNull
  public static byte[] disable(int requestId, @NotNull Collection<String> modIds) {
    if (modIds.size() > MAX_IDS) {
      throw new IllegalArgumentException("at most " + MAX_IDS + " mod ids");
    }
    for (String id : modIds) {
      if (id == null || !MOD_ID.matcher(id).matches()) {
        throw new IllegalArgumentException("not a mod id: " + id);
      }
    }
    SimpleMessageBuffer out = header(DISABLE);
    out.writeVarInt(requestId);
    out.writeVarInt(modIds.size());
    for (String id : modIds) {
      out.writeUtf(id, MAX_TEXT);
    }
    return out.toByteArray();
  }

  /** A client message, or null for a version or type this library doesn't know, or a malformed payload. */
  @Nullable
  public static Message read(@NotNull byte[] payload) {
    try {
      return decode(SimpleMessageBuffer.of(payload));
    } catch (RuntimeException malformed) {
      return null;
    }
  }

  @Nullable
  private static Message decode(SimpleMessageBuffer in) {
    int version = in.readVarInt();
    byte type = in.readByte();
    if (version != VERSION) {
      return null;
    }
    if (type == MODS) {
      int flags = in.readByte();
      int count = count(in);
      List<Mod> mods = new ArrayList<>();
      for (int i = 0; i < count; i++) {
        String id = in.readUtf(MAX_TEXT);
        String modVersion = in.readUtf(MAX_TEXT);
        mods.add(new Mod(id, modVersion, in.readByte()));
      }
      return new ModList((flags & 1) != 0, (flags & 2) != 0, Collections.unmodifiableList(mods));
    }
    if (type == RESULT) {
      int requestId = in.readVarInt();
      int offCount = count(in);
      List<String> off = new ArrayList<>();
      for (int i = 0; i < offCount; i++) {
        off.add(in.readUtf(MAX_TEXT));
      }
      int refusedCount = count(in);
      Map<String, String> refused = new LinkedHashMap<>();
      for (int i = 0; i < refusedCount; i++) {
        refused.put(in.readUtf(MAX_TEXT), in.readUtf(MAX_TEXT));
      }
      return new Result(requestId, Collections.unmodifiableList(off), Collections.unmodifiableMap(refused));
    }
    return null;
  }

  private static int count(SimpleMessageBuffer in) {
    int count = in.readVarInt();
    if (count < 0) {
      throw new IllegalArgumentException("negative count " + count);
    }
    return count;
  }

  private static SimpleMessageBuffer header(byte type) {
    SimpleMessageBuffer out = new SimpleMessageBuffer();
    out.writeVarInt(VERSION);
    out.writeByte(type);
    return out;
  }

  public abstract static class Message {
    private Message() {
    }
  }

  /** Every mod the client loaded, nested libraries included. */
  public static final class ModList extends Message {
    /** False when the client can't turn mods off: every {@code disable} comes back refused. */
    public final boolean liveChanges;
    public final boolean truncated;
    @NotNull public final List<Mod> mods;

    ModList(boolean liveChanges, boolean truncated, @NotNull List<Mod> mods) {
      this.liveChanges = liveChanges;
      this.truncated = truncated;
      this.mods = mods;
    }
  }

  public static final class Mod {
    @NotNull public final String id;
    @NotNull public final String version;
    /** Off now, for any reason. */
    public final boolean off;
    /** Off because this server asked. */
    public final boolean heldByServer;
    /** Can never be turned off (Dawn, Fabric API, renderers, ...). */
    public final boolean locked;

    Mod(@NotNull String id, @NotNull String version, int state) {
      this.id = id;
      this.version = version;
      this.off = (state & 1) != 0;
      this.heldByServer = (state & 2) != 0;
      this.locked = (state & 4) != 0;
    }
  }

  /** Every id a {@code disable} named is in exactly one of {@code off} and {@code refused} (id to reason). */
  public static final class Result extends Message {
    public final int requestId;
    @NotNull public final List<String> off;
    @NotNull public final Map<String, String> refused;

    Result(int requestId, @NotNull List<String> off, @NotNull Map<String, String> refused) {
      this.requestId = requestId;
      this.off = off;
      this.refused = refused;
    }

    /** The asked-for mods the client has and still runs. */
    @NotNull
    public List<String> stillOn() {
      List<String> on = new ArrayList<>();
      for (Map.Entry<String, String> refusal : this.refused.entrySet()) {
        if (!ABSENT.equals(refusal.getValue())) {
          on.add(refusal.getKey());
        }
      }
      return on;
    }

    /** Whether a mod was refused only for being mid-change, so the same request is worth sending again. */
    public boolean retryLater() {
      return this.refused.containsValue(CHANGED);
    }
  }
}
