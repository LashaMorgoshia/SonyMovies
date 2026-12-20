package ge.kadri.tv;

import org.junit.Test;
import static org.junit.Assert.*;
import java.io.IOException;
import java.net.SocketTimeoutException;

public class BufferingWatchdogTest {
    @Test public void longSeekBufferingOffersRecoveryOnce() {
        BufferingWatchdog w=new BufferingWatchdog();
        assertFalse(w.shouldOffer(1000,true,true));
        assertFalse(w.shouldOffer(30999,true,true));
        assertTrue(w.shouldOffer(31000,true,true));
        assertFalse(w.shouldOffer(90000,true,true));
    }
    @Test public void aNewSeekGetsItsOwnDeadline() {
        BufferingWatchdog w=new BufferingWatchdog();
        w.shouldOffer(1000,true,true);w.waitLonger(15000);w.reset();
        assertFalse(w.shouldOffer(19000,true,true));
        assertFalse(w.shouldOffer(21000,true,true));
        assertTrue(w.shouldOffer(49000,true,true));
    }
    @Test public void pausedPlaybackDoesNotPrompt() {
        BufferingWatchdog w=new BufferingWatchdog();w.shouldOffer(1000,true,true);
        assertFalse(w.shouldOffer(32000,true,false));
        assertFalse(w.shouldOffer(90000,true,true));
        assertTrue(w.shouldOffer(120000,true,true));
    }
    @Test public void successfulPlaybackClearsThePreviousStall() {
        BufferingWatchdog w=new BufferingWatchdog();w.waitLonger(0);
        assertFalse(w.shouldOffer(10000,false,true));
        assertFalse(w.shouldOffer(20000,true,true));
        assertTrue(w.shouldOffer(50000,true,true));
    }
    @Test public void eachExtraMinuteStartsWhenViewerChoosesToWait() {
        BufferingWatchdog w=new BufferingWatchdog();
        w.shouldOffer(0,true,true);
        assertTrue(w.shouldOffer(30000,true,true));
        w.waitLonger(47000);
        assertFalse(w.shouldOffer(106999,true,true));
        assertTrue(w.shouldOffer(107000,true,true));
        assertFalse(w.shouldOffer(110000,true,true));
        w.waitLonger(120000);
        assertFalse(w.shouldOffer(179999,true,true));
        assertTrue(w.shouldOffer(180000,true,true));
    }
    @Test public void retriesRequireAnActualFailureAndStopAtTheDeadline() {
        BufferingWatchdog w=new BufferingWatchdog();
        assertFalse(w.scheduleRetry(0));
        w.waitLonger(10000);
        assertFalse(w.shouldRetry(20000));
        assertTrue(w.scheduleRetry(21000));
        assertTrue(w.retryPending());
        assertFalse(w.shouldRetry(25999));
        assertTrue(w.shouldRetry(26000));
        assertFalse(w.shouldRetry(27000));
        assertTrue(w.scheduleRetry(69000));
        assertTrue(w.shouldOffer(70000,true,true));
        assertFalse(w.shouldRetry(74000));
        assertFalse(w.scheduleRetry(74000));
        w.reset();
        assertFalse(w.retryPending());
    }
    @Test public void playbackResumingCancelsAnyScheduledRetry() {
        BufferingWatchdog w=new BufferingWatchdog();
        w.waitLonger(0);
        assertTrue(w.scheduleRetry(1000));
        assertFalse(w.shouldOffer(2000,false,true));
        assertFalse(w.retryPending());
        assertFalse(w.shouldRetry(6000));
        assertFalse(w.scheduleRetry(7000));
    }
    @Test public void serverOverloadCanBeRetriedButMissingMediaCannot() {
        assertTrue(VideoDataSource.isTemporaryStatus(503));
        assertTrue(VideoDataSource.isTemporaryStatus(504));
        assertTrue(VideoDataSource.isTemporaryStatus(429));
        assertFalse(VideoDataSource.isTemporaryStatus(404));
        assertFalse(VideoDataSource.isTemporaryStatus(403));
    }
    @Test public void emptySuccessfulHttpResponseAllowsAnotherVideoTrack() {
        assertTrue(new VideoDataSource.ErrorPolicy().isEligibleForFallback(new VideoDataSource.EmptySegmentException()));
    }
    @Test public void wrappedEmptySegmentStillAllowsTrackFallback() {
        assertTrue(new VideoDataSource.ErrorPolicy().isEligibleForFallback(new IOException(new VideoDataSource.EmptySegmentException())));
    }
    @Test public void connectionTimeoutDoesNotBlackListAHealthyVideoTrack() {
        assertFalse(new VideoDataSource.ErrorPolicy().isEligibleForFallback(new SocketTimeoutException("read timed out")));
    }
}
