package com.bnt.heypause;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class MicChooserTest {

    private static final int TRY = ModeConfig.frames(3_000);

    private final ModeConfig config = ModeConfig.forMode(ModeConfig.Mode.NORMAL);
    private final MicChooser chooser = new MicChooser();

    @Test
    public void withoutAnEarphoneMicThePhoneMicIsUsed() {
        chooser.reset(false, MicChooser.Choice.AUTO);
        assertEquals(MicChooser.Mic.PHONE, chooser.mic());
        assertFalse(changesWithin(5_000, -30));
    }

    @Test
    public void aQuietEarphoneMicIsKept() {
        chooser.reset(true, MicChooser.Choice.AUTO);
        assertFalse(changesWithin(5_000, -57));
        assertEquals(MicChooser.Mic.EARPHONE, chooser.mic());
    }

    @Test
    public void aLeakingEarphoneMicLosesToAQuietPhoneMic() {
        chooser.reset(true, MicChooser.Choice.AUTO);
        assertTrue(changesWithin(TRY, -42));
        assertEquals(MicChooser.Mic.PHONE, chooser.mic());
        assertFalse(changesWithin(5_000, -57));
        assertEquals(MicChooser.Mic.PHONE, chooser.mic());
    }

    @Test
    public void inANoisyPlaceTheEarphoneMicComesBackAndRestsBeforeTheNextTry() {
        chooser.reset(true, MicChooser.Choice.AUTO);
        assertTrue(changesWithin(TRY, -35));
        assertTrue(changesWithin(TRY, -36));
        assertEquals(MicChooser.Mic.EARPHONE, chooser.mic());
        assertFalse(changesWithin(ModeConfig.frames(60_000), -35));
        assertTrue(changesWithin(TRY, -35));
    }

    @Test
    public void aPhoneMicThatFailsIsNotTriedAgain() {
        chooser.reset(true, MicChooser.Choice.AUTO);
        assertTrue(changesWithin(TRY, -40));
        chooser.phoneMicFailed();
        assertEquals(MicChooser.Mic.EARPHONE, chooser.mic());
        assertFalse(changesWithin(5_000, -40));
        chooser.reset(true, MicChooser.Choice.AUTO);
        assertFalse(changesWithin(5_000, -40));
    }

    @Test
    public void aFixedChoiceNeverChanges() {
        chooser.reset(true, MicChooser.Choice.EARPHONE);
        assertFalse(changesWithin(5_000, -30));
        chooser.reset(true, MicChooser.Choice.PHONE);
        assertEquals(MicChooser.Mic.PHONE, chooser.mic());
        assertFalse(changesWithin(5_000, -30));
    }

    private boolean changesWithin(int frames, float backgroundDb) {
        for (int i = 0; i < frames; i++) {
            if (chooser.onFrame(backgroundDb, config)) {
                return true;
            }
        }
        return false;
    }
}
