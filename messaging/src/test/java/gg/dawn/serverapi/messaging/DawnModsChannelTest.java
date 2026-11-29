package gg.dawn.serverapi.messaging;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import org.junit.jupiter.api.Test;

class DawnModsChannelTest {

  @Test
  void writesWhatTheClientReads() {
    assertArrayEquals(new byte[] {1, 0}, DawnModsChannel.query());
    assertArrayEquals(
        new byte[] {1, 1, 7, 2, 4, 'a', 'b', 'c', 'd', 2, 'e', 'f'},
        DawnModsChannel.disable(7, Arrays.asList("abcd", "ef")));
  }

  @Test
  void readsAResult() {
    SimpleMessageBuffer out = header(1);
    out.writeVarInt(7);
    out.writeVarInt(1);
    out.writeUtf("freecam");
    out.writeVarInt(2);
    out.writeUtf("fabric-api");
    out.writeUtf("core");
    out.writeUtf("minimap");
    out.writeUtf(DawnModsChannel.ABSENT);

    DawnModsChannel.Result result =
        assertInstanceOf(DawnModsChannel.Result.class, DawnModsChannel.read(out.toByteArray()));
    assertEquals(7, result.requestId);
    assertEquals(Collections.singletonList("freecam"), result.off);
    assertEquals("core", result.refused.get("fabric-api"));
    assertEquals(Collections.singletonList("fabric-api"), result.stillOn());
    assertFalse(result.retryLater());
  }

  @Test
  void readsAModList() {
    SimpleMessageBuffer out = header(0);
    out.writeByte((byte) 1);
    out.writeVarInt(1);
    out.writeUtf("freecam");
    out.writeUtf("1.3.2");
    out.writeByte((byte) 3);

    DawnModsChannel.ModList list =
        assertInstanceOf(DawnModsChannel.ModList.class, DawnModsChannel.read(out.toByteArray()));
    assertTrue(list.liveChanges);
    assertFalse(list.truncated);
    assertEquals("freecam", list.mods.get(0).id);
    assertTrue(list.mods.get(0).off);
    assertTrue(list.mods.get(0).heldByServer);
    assertFalse(list.mods.get(0).locked);
  }

  @Test
  void anUnknownVersionOrATruncatedPayloadReadsAsNull() {
    assertNull(DawnModsChannel.read(new byte[] {2, 0}));
    assertNull(DawnModsChannel.read(new byte[] {1, 1, 7, 3}));
  }

  @Test
  void rejectsWhatIsNotAModId() {
    assertThrows(IllegalArgumentException.class, () -> DawnModsChannel.disable(1, Arrays.asList("Freecam")));
    assertThrows(IllegalArgumentException.class, () -> DawnModsChannel.disable(1, Arrays.asList("x")));
    assertThrows(IllegalArgumentException.class, () -> DawnModsChannel.disable(1, Arrays.asList((String) null)));
  }

  @Test
  void aModThatWasMidChangeIsWorthRetrying() {
    SimpleMessageBuffer out = header(1);
    out.writeVarInt(3);
    out.writeVarInt(0);
    out.writeVarInt(1);
    out.writeUtf("freecam");
    out.writeUtf(DawnModsChannel.CHANGED);

    DawnModsChannel.Result result =
        assertInstanceOf(DawnModsChannel.Result.class, DawnModsChannel.read(out.toByteArray()));
    assertTrue(result.retryLater());
    assertEquals(Collections.singletonList("freecam"), result.stillOn());
  }

  @Test
  void aNegativeCountReadsAsNull() {
    SimpleMessageBuffer out = header(1);
    out.writeVarInt(1);
    out.writeVarInt(-1);
    assertNull(DawnModsChannel.read(out.toByteArray()));
  }

  private static SimpleMessageBuffer header(int type) {
    SimpleMessageBuffer out = new SimpleMessageBuffer();
    out.writeVarInt(DawnModsChannel.VERSION);
    out.writeByte((byte) type);
    return out;
  }
}
