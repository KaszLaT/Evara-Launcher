package net.kdt.pojavlaunch.modloaders.modpacks.api;

import androidx.annotation.Nullable;

import com.kdt.mcgui.ProgressLayout;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.utils.DownloadControl;
import net.kdt.pojavlaunch.utils.DownloadUtils;

import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.concurrent.Callable;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

public class ModDownloader {
    private static final ThreadLocal<byte[]> sThreadLocalBuffer = new ThreadLocal<>();
    private final ThreadPoolExecutor mDownloadPool = new ThreadPoolExecutor(4,4,100, TimeUnit.MILLISECONDS,
            new LinkedBlockingQueue<>());
    private final AtomicBoolean mTerminator = new AtomicBoolean(false);
    private final AtomicLong mDownloadSize = new AtomicLong(0);
    private final Object mExceptionSyncPoint = new Object();
    private final File mDestinationDirectory;
    private final boolean mUseFileCount;
    private final String mControlKey;
    private IOException mFirstIOException;
    private long mTotalSize;

    public ModDownloader(File destinationDirectory) {
        this(destinationDirectory, false);
    }

    public ModDownloader(File destinationDirectory, boolean useFileCount) {
        this(destinationDirectory, useFileCount, ProgressLayout.INSTALL_MODPACK);
    }

    public ModDownloader(File destinationDirectory, boolean useFileCount, @Nullable String controlKey) {
        this.mDownloadPool.setRejectedExecutionHandler(new ThreadPoolExecutor.DiscardPolicy());
        this.mDestinationDirectory = destinationDirectory;
        this.mUseFileCount = useFileCount;
        this.mControlKey = controlKey;
    }

    public void submitDownload(int fileSize, String relativePath, @Nullable String downloadHash, String... url) {
        if(mUseFileCount) mTotalSize += 1;
        else mTotalSize += fileSize;
        mDownloadPool.execute(new DownloadTask(url, new File(mDestinationDirectory, relativePath), downloadHash));
    }

    public void submitDownload(FileInfoProvider infoProvider) {
        if(!mUseFileCount) throw new RuntimeException("This method can only be used in a file-counting ModDownloader");
        mTotalSize += 1;
        mDownloadPool.execute(new FileInfoQueryTask(infoProvider));
    }

    public void awaitFinish(Tools.DownloaderFeedback feedback) throws IOException {
        try {
            mDownloadPool.shutdown();
            while(!mDownloadPool.awaitTermination(20, TimeUnit.MILLISECONDS) && !mTerminator.get()) {
                reportProgress(feedback);
            }
            if(mTerminator.get()) {
                mDownloadPool.shutdownNow();
                synchronized (mExceptionSyncPoint) {
                    if(mFirstIOException == null) mExceptionSyncPoint.wait();
                    throw mFirstIOException;
                }
            }
        }catch (InterruptedException e) {
            e.printStackTrace();
        }
    }

    /** Retried bytes can push the aggregate over 100%; clamp it for the progress UI. */
    private void reportProgress(Tools.DownloaderFeedback feedback) {
        long total = Math.max(0L, mTotalSize);
        long done = Math.max(0L, mDownloadSize.get());
        if (total > 0 && done > total) done = total;
        feedback.updateProgress((int) Math.min(Integer.MAX_VALUE, done),
                (int) Math.min(Integer.MAX_VALUE, total));
    }

    private static byte[] getThreadLocalBuffer() {
        byte[] buffer = sThreadLocalBuffer.get();
        if(buffer != null) return buffer;
        buffer = new byte[8192];
        sThreadLocalBuffer.set(buffer);
        return buffer;
    }

    private void downloadFailed(IOException exception) {
        mTerminator.set(true);
        synchronized (mExceptionSyncPoint) {
            if(mFirstIOException == null) {
                mFirstIOException = exception;
                mExceptionSyncPoint.notify();
            }
        }
    }

    class FileInfoQueryTask implements Runnable {
        private final FileInfoProvider mFileInfoProvider;
        public FileInfoQueryTask(FileInfoProvider fileInfoProvider) {
            this.mFileInfoProvider = fileInfoProvider;
        }
        @Override
        public void run() {
            try {
                FileInfo fileInfo = mFileInfoProvider.getFileInfo();
                if(fileInfo == null) return;
                new DownloadTask(new String[]{fileInfo.url},
                        new File(mDestinationDirectory, fileInfo.relativePath), fileInfo.sha1).run();
            }catch (IOException e) {
                downloadFailed(e);
            }
        }
    }

    class DownloadTask implements Runnable, Tools.DownloaderFeedback, DownloadControl.KeyedFeedback {
        private final String[] mDownloadUrls;
        private final File mDestination;
        private final String mSha1;
        private int last = 0;

        public DownloadTask(String[] downloadurls,
                            File downloadDestination, String downloadHash) {
            this.mDownloadUrls = downloadurls;
            this.mDestination = downloadDestination;
            this.mSha1 = downloadHash;
        }

        /** Lets the monitored copy loop apply deck pause/stop to modpack file transfers. */
        @Override
        public String getControlKey() {
            return mControlKey;
        }

        @Override
        public void run() {
            IOException lastFailure = null;
            for(String sourceUrl : mDownloadUrls) {
                try {
                    DownloadUtils.ensureSha1(mDestination, mSha1, (Callable<Void>) () -> {
                        IOException exception = tryDownload(sourceUrl);
                        if(exception != null) {
                            throw exception;
                        }
                        return null;
                    });
                    // A verified file from any mirror is final. Continuing to the
                    // next mirror re-downloaded the same file and a later mirror
                    // failure aborted an install that had already succeeded.
                    return;
                } catch (IOException e) {
                    if (DownloadControl.isCancellation(e)) {
                        downloadFailed(e);
                        return;
                    }
                    lastFailure = e;
                } catch (RuntimeException e) {
                    // ensureSha1 wraps checked exceptions coming from its Callable.
                    Throwable cause = e.getCause();
                    if (cause instanceof IOException) {
                        IOException io = (IOException) cause;
                        if (DownloadControl.isCancellation(io)) {
                            downloadFailed(io);
                            return;
                        }
                        lastFailure = io;
                    } else {
                        downloadFailed(new IOException("Failed to download " + sourceUrl, e));
                        return;
                    }
                }
            }
            // Only report failure after every mirror URL has been tried.
            if(lastFailure != null) downloadFailed(lastFailure);
        }

        private IOException tryDownload(String sourceUrl) {
            IOException exception = null;
            for (int i = 0; i < 5; i++) {
                try {
                    DownloadUtils.downloadFileMonitored(sourceUrl, mDestination, getThreadLocalBuffer(), this);
                    if(mUseFileCount) mDownloadSize.addAndGet(1);
                    return null;
                } catch (InterruptedIOException e) {
                    Thread.currentThread().interrupt();
                    return e;
                } catch (IOException e) {
                    if (DownloadControl.isCancellation(e)) {
                        // User stopped the transfer — no retries, fail the pool at once.
                        return e;
                    }
                    e.printStackTrace();
                    exception = e;
                }
                if(!mUseFileCount) {
                    // Keep the aggregate monotonic: the partial bytes of a failed
                    // attempt are real transfer progress. Subtracting them made the
                    // UI jump backwards (0.5 MB -> 0.3 MB) before the retry.
                    last = 0;
                }
            }
            return exception;
        }

        @Override
        public void updateProgress(int curr, int max) {
            if(mUseFileCount) return;
            mDownloadSize.addAndGet(curr - last);
            last = curr;
        }
    }

    public static class FileInfo {
        public final String url;
        public final String relativePath;
        public final String sha1;

        public FileInfo(String url, String relativePath, @Nullable String sha1) {
            this.url = url;
            this.relativePath = relativePath;
            this.sha1 = sha1;
        }
    }

    public interface FileInfoProvider {
        FileInfo getFileInfo() throws IOException;
    }
}
