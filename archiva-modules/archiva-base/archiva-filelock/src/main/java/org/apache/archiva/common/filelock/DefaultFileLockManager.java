package org.apache.archiva.common.filelock;

/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *  http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

import org.apache.commons.lang3.time.StopWatch;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.channels.ClosedChannelException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * @author Olivier Lamy
 * @since 2.0.0
 */
@Service("fileLockManager#default")
public class DefaultFileLockManager
    implements FileLockManager
{
    // TODO currently we create lock for read and write!!
    // the idea could be to store lock here with various clients read/write
    // only read could be a more simple lock and acquire a write lock means waiting the end of all reading threads
    private static final ConcurrentMap<Path, Lock> lockFiles = new ConcurrentHashMap<Path, Lock>( 64 );

    /** Pause between acquisition attempts while another holder works (see #97). */
    private static final long RETRY_BACKOFF_MILLIS = 25;

    private boolean skipLocking = true;

    private Logger log = LoggerFactory.getLogger( getClass() );

    private int timeout = 0;


    @Override
    public Lock readFileLock( Path file )
        throws FileLockException, FileLockTimeoutException
    {
        if ( skipLocking )
        {
            return new Lock( file );

        }
        StopWatch stopWatch = new StopWatch();
        boolean acquired = false;
        try {
            mkdirs(file.getParent());
        } catch (IOException e) {
            throw new FileLockException("Could not create directories "+file.getParent(), e);
        }

        Lock lock = null;

        stopWatch.start();

        while ( !acquired )
        {
            // Make sure that not a bad lock is returned, if a exception was thrown.
            lock = null;

            if ( timeout > 0 )
            {
                long delta = stopWatch.getTime();
                log.debug( "delta {}, timeout {}", delta, timeout );
                if ( delta > timeout )
                {
                    log.warn( "Cannot acquire read lock within {} millis. Will skip the file: {}", timeout, file );
                    // we could not get the lock within the timeout period, so  throw  FileLockTimeoutException
                    throw new FileLockTimeoutException();
                }
            }

            Lock current = lockFiles.get( file );

            if ( current != null )
            {
                log.trace( "read lock file exist continue wait" );
                sleepBeforeRetry( file );
                continue;
            }

            try
            {
                lock = new Lock( file, false );
                createNewFileQuietly( file );
                if ( !lock.openLock( false, timeout > 0 ) )
                {
                    // another process holds the lock and the timeout is set: retry after a
                    // backoff instead of reporting a never-acquired lock as acquired (see #98)
                    closeLockQuietly( lock );
                    lock = null;
                    sleepBeforeRetry( file );
                    continue;
                }
                // We are not returning an existing lock. If the lock is not
                // exclusive, another thread may release the lock and the client
                // knows nothing about it.
                // The only atomic operation is the putIfAbsent operation, so if
                // this returns null everything is OK, otherwise we should start at
                // the beginning.
                current = lockFiles.putIfAbsent( file, lock );
                if ( current == null )
                {
                    // Success
                    acquired = true;
                } else {
                    // We try again
                    lock.close();
                    lock=null;
                }
            }
            catch ( FileNotFoundException | NoSuchFileException e )
            {

                log.debug( "read Lock skip: {} try to create file", e.getMessage() );
                createNewFileQuietly( file );
            }
            catch ( IOException e )
            {
                // the Lock constructor already opened the channel; without closing it here
                // every failed attempt leaks a file descriptor (see #98)
                closeLockQuietly( lock );
                throw new FileLockException( e.getMessage(), e );
            }
            catch ( IllegalStateException e )
            {
                // same FD-leak path as above: the channel is open when openLock throws (see #98)
                closeLockQuietly( lock );
                lock = null;
                log.trace( "openLock {}:{}", e.getClass(), e.getMessage() );
                sleepBeforeRetry( file );
            }
        }

        return lock;

    }


    @Override
    public Lock writeFileLock( Path file )
        throws FileLockException, FileLockTimeoutException
    {
        if ( skipLocking )
        {
            return new Lock( file );
        }

        try {
            mkdirs( file.getParent() );
        } catch (IOException e) {
            throw new FileLockException("Could not create directory "+file.getParent(), e);
        }

        StopWatch stopWatch = new StopWatch();
        boolean acquired = false;

        Lock lock = null;

        stopWatch.start();

        while ( !acquired )
        {
            // Make sure that not a bad lock is returned, if a exception was thrown.
            lock = null;
            if ( timeout > 0 )
            {
                long delta = stopWatch.getTime();
                log.debug( "delta {}, timeout {}", delta, timeout );
                if ( delta > timeout )
                {
                    log.warn( "Cannot acquire write lock within {} millis. Will skip the file: {}", timeout, file );
                    // we could not get the lock within the timeout period, so throw FileLockTimeoutException
                    throw new FileLockTimeoutException();
                }
            }

            Lock current = lockFiles.get( file );

            try
            {

                if ( current != null )
                {
                    log.trace( "write lock file exist continue wait" );
                    sleepBeforeRetry( file );

                    continue;
                }
                lock = new Lock( file, true );
                createNewFileQuietly( file );
                if ( !lock.openLock( true, timeout > 0 ) )
                {
                    // another process holds the lock and the timeout is set: retry after a
                    // backoff instead of reporting a never-acquired lock as acquired (see #98)
                    closeLockQuietly( lock );
                    lock = null;
                    sleepBeforeRetry( file );
                    continue;
                }
                // We are not returning an existing lock. If the lock is not
                // exclusive, another thread may release the lock and the client
                // knows nothing about it.
                // The only atomic operation is the putIfAbsent operation, so if
                // this returns null everything is OK, otherwise we should start at
                // the beginning.
                current = lockFiles.putIfAbsent( file, lock );
                if ( current == null )
                {
                    // Success
                    acquired = true;
                } else {
                    // We try again
                    lock.close();
                    lock=null;
                }
            }
            catch ( FileNotFoundException | NoSuchFileException e )
            {

                log.debug( "write Lock skip: {} try to create file", e.getMessage() );
                createNewFileQuietly( file );
            }
            catch ( IOException e )
            {
                // the Lock constructor already opened the channel; without closing it here
                // every failed attempt leaks a file descriptor (see #98)
                closeLockQuietly( lock );
                throw new FileLockException( e.getMessage(), e );
            }
            catch ( IllegalStateException e )
            {
                // same FD-leak path as above: the channel is open when openLock throws (see #98)
                closeLockQuietly( lock );
                lock = null;
                log.trace( "openLock {}:{}", e.getClass(), e.getMessage() );
                sleepBeforeRetry( file );
            }
        }

        return lock;


    }

    /**
     * Parks briefly between lock-acquisition attempts. The wait loops below re-check the
     * lock map on every iteration; without a pause a contended lock burns a full core
     * (see #97).
     */
    private void sleepBeforeRetry( Path file ) throws FileLockException
    {
        try
        {
            Thread.sleep( RETRY_BACKOFF_MILLIS );
        }
        catch ( InterruptedException e )
        {
            Thread.currentThread().interrupt();
            throw new FileLockException( "Interrupted while waiting for a lock on " + file, e );
        }
    }

    /**
     * Closes a {@link Lock} whose channel was opened but whose acquisition failed or was
     * abandoned, so the failed attempt does not leak the file descriptor (see #98).
     */
    private void closeLockQuietly( Lock lock )
    {
        if ( lock == null )
        {
            return;
        }
        try
        {
            lock.close();
        }
        catch ( IOException e )
        {
            log.debug( "Could not close abandoned lock on {}: {}", lock.getFile(), e.getMessage() );
        }
    }

     private void createNewFileQuietly( Path file )
    {
        try
        {
            Files.createFile(file);
        }
        catch ( IOException e )
        {
            // skip that
        }
    }

    @Override
    public void release( Lock lock )
        throws FileLockException
    {
        if ( lock == null )
        {
            log.debug( "skip releasing null" );
            return;
        }
        if ( skipLocking )
        {
            return;
        }
        try
        {
            // Close before dropping the map entry: removing first leaves a window in which
            // the path looks unlocked while the OS lock is still held (see #98). The removal
            // stays in a finally so a failed close cannot pin waiters on a stale entry.
            lock.close();
        }
        catch ( ClosedChannelException e )
        {
            // skip this one
            log.debug( "ignore ClosedChannelException: {}", e.getMessage() );
        }
        catch ( IOException e )
        {
            lockFiles.remove( lock.getFile() );
            throw new FileLockException( e.getMessage(), e );
        }
        lockFiles.remove( lock.getFile() );
    }

    @Override
    public void clearLockFiles()
    {
        lockFiles.clear();
    }

    private Path mkdirs( Path directory ) throws IOException {
        return Files.createDirectories(directory);
    }

    @Override
    public int getTimeout()
    {
        return timeout;
    }

    @Override
    public void setTimeout( int timeout )
    {
        this.timeout = timeout;
    }

    @Override
    public boolean isSkipLocking()
    {
        return skipLocking;
    }

    @Override
    public void setSkipLocking( boolean skipLocking )
    {
        this.skipLocking = skipLocking;
    }
}
