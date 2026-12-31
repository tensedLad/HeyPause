package com.bnt.heypause;

import static com.bnt.heypause.DecisionEngine.State.DUCKED;
import static com.bnt.heypause.DecisionEngine.State.LISTENING;
import static com.bnt.heypause.DecisionEngine.State.OFF;
import static com.bnt.heypause.DecisionEngine.State.PAUSED;
import static com.bnt.heypause.DecisionEngine.State.SUSPENDED;
import static com.bnt.heypause.DecisionEngine.State.WAITING;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

/** Normal mode: 8 dB margin, trigger needs 8 of 16 frames, pause needs 47 frames. */
public class DecisionEngineTest {

    private static final float BACKGROUND = -50;
    private static final float NEAR = -30;

    private final DecisionEngine engine =
            new DecisionEngine(ModeConfig.forMode(ModeConfig.Mode.NORMAL));

    @Test
    public void waitsForMusic() {
        assertEquals(OFF, engine.state());
        engine.start();
        assertEquals(WAITING, engine.state());
        engine.setMusicPlaying(true);
        assertEquals(LISTENING, engine.state());
        engine.setMusicPlaying(false);
        quiet(156);
        assertEquals(LISTENING, engine.state());
        quiet(1);
        assertEquals(WAITING, engine.state());
        engine.stop();
        assertEquals(OFF, engine.state());
    }

    @Test
    public void speechDucksAfterTheHoldTime() {
        listen();
        speech(15);
        assertEquals(LISTENING, engine.state());
        speech(1);
        assertEquals(DUCKED, engine.state());
        assertEquals(1, engine.triggerCount());
    }

    @Test
    public void aCoughDoesNotTrigger() {
        listen();
        quiet(20);
        speech(7);
        quiet(100);
        assertEquals(LISTENING, engine.state());
        assertEquals(0, engine.triggerCount());
    }

    @Test
    public void halfOfTheHoldTimeIsEnoughForAShortWord() {
        listen();
        quiet(20);
        speech(7);
        assertEquals(LISTENING, engine.state());
        speech(1);
        assertEquals(DUCKED, engine.state());
    }

    @Test
    public void speechMustReachTheMargin() {
        listen();
        frames(100, true, BACKGROUND + 7.9f, true);
        assertEquals(LISTENING, engine.state());
        frames(16, true, BACKGROUND + 8, true);
        assertEquals(DUCKED, engine.state());
    }

    @Test
    public void loudNoiseThatIsNotSpeechIsIgnored() {
        listen();
        frames(200, false, 0, true);
        assertEquals(LISTENING, engine.state());
        assertFalse(engine.isNearSpeech());
    }

    @Test
    public void nothingTriggersBeforeTheBackgroundIsKnown() {
        listen();
        frames(200, true, NEAR, false);
        assertEquals(LISTENING, engine.state());
    }

    @Test
    public void aConversationPausesAndQuietBringsMusicBack() {
        listen();
        speech(46);
        assertEquals(DUCKED, engine.state());
        speech(1);
        assertEquals(PAUSED, engine.state());
        assertEquals(1, engine.pauseCount());

        quiet(312);
        assertEquals(PAUSED, engine.state());
        quiet(1);
        assertEquals(LISTENING, engine.state());
    }

    @Test
    public void aShortRemarkOnlyDucks() {
        listen();
        speech(20);
        quiet(93);
        assertEquals(DUCKED, engine.state());
        quiet(1);
        assertEquals(LISTENING, engine.state());
        assertEquals(0, engine.pauseCount());
    }

    @Test
    public void oldSpeechDoesNotCountTowardsAPause() {
        listen();
        // 20 frames of speech every 100 frames: never 47 within the 125-frame window.
        for (int i = 0; i < 10; i++) {
            speech(20);
            quiet(80);
        }
        assertEquals(0, engine.pauseCount());
    }

    @Test
    public void talkingKeepsTheMusicPaused() {
        pause();
        for (int i = 0; i < 10; i++) {
            quiet(300);
            speech(5);
        }
        assertEquals(PAUSED, engine.state());
        assertEquals(1, engine.pauseCount());
    }

    @Test
    public void pressingPlayWinsForTenSeconds() {
        pause();
        engine.setMusicPlaying(false);
        quiet(10);
        engine.setMusicPlaying(true);
        quiet(15);
        assertEquals(PAUSED, engine.state());
        quiet(1);
        assertEquals(LISTENING, engine.state());

        speech(ModeConfig.frames(10_000));
        assertEquals(LISTENING, engine.state());
        speech(16);
        assertEquals(DUCKED, engine.state());
    }

    @Test
    public void musicThatFadesOutSlowlyIsNotTheUser() {
        pause();
        speech(60);
        assertEquals(PAUSED, engine.state());
    }

    @Test
    public void aShortSoundWhilePausedIsNotTheUser() {
        pause();
        engine.setMusicPlaying(false);
        quiet(10);
        for (int i = 0; i < 5; i++) {
            engine.setMusicPlaying(true);
            quiet(10);
            engine.setMusicPlaying(false);
            quiet(10);
        }
        assertEquals(PAUSED, engine.state());
    }

    @Test
    public void aLongConversationStaysPausedWithTheMusicOff() {
        pause();
        engine.setMusicPlaying(false);
        speech(2_000);
        assertEquals(PAUSED, engine.state());
    }

    @Test
    public void givesTheMusicAppTimeToStartAgain() {
        pause();
        engine.setMusicPlaying(false);
        quiet(313);
        assertEquals(LISTENING, engine.state());
        quiet(100);
        engine.setMusicPlaying(true);
        quiet(1_000);
        assertEquals(LISTENING, engine.state());
    }

    @Test
    public void waitsWhenTheMusicAppDoesNotStartAgain() {
        pause();
        engine.setMusicPlaying(false);
        quiet(313 + 157);
        assertEquals(WAITING, engine.state());
    }

    @Test
    public void musicStartingAfterResumeKeepsTheQuietPeriod() {
        pause();
        engine.setMusicPlaying(false);
        quiet(10);
        engine.onUserPlay();
        quiet(20);
        engine.setMusicPlaying(true);
        speech(200);
        assertEquals(LISTENING, engine.state());
    }

    @Test
    public void aGapBetweenSongsIsIgnored() {
        listen();
        engine.setMusicPlaying(false);
        quiet(60);
        engine.setMusicPlaying(true);
        quiet(120);
        assertEquals(LISTENING, engine.state());
    }

    @Test
    public void aCallSuspendsAndThenStartsFresh() {
        pause();
        engine.setSuspended(true);
        speech(100);
        assertEquals(SUSPENDED, engine.state());
        engine.setSuspended(false);
        assertEquals(LISTENING, engine.state());
        speech(15);
        assertEquals(LISTENING, engine.state());
    }

    @Test
    public void musicChangesDuringACallAreRemembered() {
        listen();
        engine.setSuspended(true);
        engine.setMusicPlaying(false);
        quiet(157);
        assertEquals(WAITING, engine.state());
        engine.setMusicPlaying(true);
        assertEquals(SUSPENDED, engine.state());
        engine.setSuspended(false);
        assertEquals(LISTENING, engine.state());
    }

    @Test
    public void softerSpeechCountsOnceTheSongIsQuieter() {
        listen();
        frames(100, true, BACKGROUND + 5, true);
        assertEquals(LISTENING, engine.state());
        speech(16);
        assertEquals(DUCKED, engine.state());
        frames(47, true, BACKGROUND + 5, true);
        assertEquals(PAUSED, engine.state());
    }

    @Test
    public void losingTheEarphonesNeverBringsTheMusicBack() {
        pause();
        engine.onEarphonesLost();
        quiet(1_000);
        assertEquals(WAITING, engine.state());
    }

    @Test
    public void numbersCanChangeWhileListening() {
        listen();
        speech(10);
        ModeConfig config = ModeConfig.forMode(ModeConfig.Mode.NORMAL);
        config.holdMs = 12_000;
        engine.setConfig(config);
        speech(ModeConfig.frames(12_000) - 1);
        assertEquals(LISTENING, engine.state());
        speech(1);
        assertEquals(DUCKED, engine.state());
    }

    private void listen() {
        engine.setMusicPlaying(true);
        engine.start();
    }

    private void pause() {
        listen();
        speech(47);
        assertEquals(PAUSED, engine.state());
    }

    private void speech(int count) {
        frames(count, true, NEAR, true);
    }

    private void quiet(int count) {
        frames(count, false, BACKGROUND, true);
    }

    private void frames(int count, boolean speech, float level, boolean ready) {
        for (int i = 0; i < count; i++) {
            engine.onFrame(speech, level, BACKGROUND, ready);
        }
    }
}
