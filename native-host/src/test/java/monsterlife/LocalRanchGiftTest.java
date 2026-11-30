package monsterlife;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class LocalRanchGiftTest {
    @TempDir Path ranch;

    @Test void receivedItemsSurviveAnotherSessionWithTheExactContents() throws Exception {
        Path first = new LocalRanchGift(ranch).receive("OBJECT_A", 3, 2);
        Path second = new LocalRanchGift(ranch).receive("OBJECT_B", 1, 3);
        var receipt = new Gson().fromJson(Files.readString(first), LocalRanchGift.Receipt.class);
        assertEquals("local_clover",receipt.recipient());
        assertEquals("OBJECT_A",receipt.item());
        assertEquals(3,receipt.amount());
        assertEquals(2,receipt.location());
        assertNotEquals(first,second);
        assertTrue(Files.isRegularFile(second));
        try (var files = Files.list(ranch.resolve("inbox"))) { assertEquals(2,files.count()); }
    }

    @Test void aStorageFailureIsReportedAndInvalidItemsCannotCreateReceipts() throws Exception {
        var gift = new LocalRanchGift(ranch);
        assertThrows(IOException.class, () -> gift.receive("",5,2));
        assertThrows(IOException.class, () -> gift.receive("OBJECT",0,3));
        assertFalse(Files.exists(ranch.resolve("inbox")));
        Files.writeString(ranch.resolve("inbox"),"busy");
        assertThrows(IOException.class, () -> gift.receive("OBJECT",3,2));
        assertEquals("busy",Files.readString(ranch.resolve("inbox")));
    }
}
