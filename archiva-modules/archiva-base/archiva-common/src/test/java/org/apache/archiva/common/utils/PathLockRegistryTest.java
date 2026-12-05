package org.apache.archiva.common.utils;

/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.locks.ReentrantLock;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * The promotion locks used to replace {@code synchronized (path.intern())} must map every
 * lexical form of one target path to the same lock, including forms reached through a
 * symlink, while staying a bounded, reusable set of monitors.
 *
 * @see <a href="https://github.com/alsutton/archiva/issues/99">issue #99</a>
 */
public class PathLockRegistryTest
{
    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    private Path base;

    @Before
    public void setUp()
        throws Exception
    {
        base = temporaryFolder.newFolder().toPath().toRealPath();
    }

    @Test
    public void dotSegmentsDoNotSplitTheLock()
    {
        ReentrantLock viaDots = PathLockRegistry.lockFor( base.resolve( "a" ).resolve( "." ).resolve( "b" ) );
        ReentrantLock plain = PathLockRegistry.lockFor( base.resolve( "a" ).resolve( "b" ) );
        assertSame( "a/./b and a/b must share one lock", plain, viaDots );
    }

    @Test
    public void symlinkedAndDirectPathsShareTheLock()
        throws IOException
    {
        Path sub = Files.createDirectory( base.resolve( "sub" ) );
        Path link = Files.createSymbolicLink( base.resolve( "link" ), sub );

        // neither target exists yet; the lock must still be derived from the resolved ancestor
        ReentrantLock viaLink = PathLockRegistry.lockFor( link.resolve( "file.txt" ) );
        ReentrantLock direct = PathLockRegistry.lockFor( sub.resolve( "file.txt" ) );
        assertSame( "a path through a symlink and the real path must share one lock", direct, viaLink );
    }

    @Test
    public void existingFileResolvesThroughSymlink()
        throws IOException
    {
        Path sub = Files.createDirectory( base.resolve( "sub" ) );
        Path file = Files.createFile( sub.resolve( "file.txt" ) );
        Path link = Files.createSymbolicLink( base.resolve( "link" ), sub );

        ReentrantLock viaLink = PathLockRegistry.lockFor( link.resolve( "file.txt" ) );
        ReentrantLock direct = PathLockRegistry.lockFor( file );
        assertSame( direct, viaLink );
    }

    @Test
    public void lexicalKeysAreNormalized()
    {
        assertSame(
            PathLockRegistry.lockForKey( "/x/a/b" ),
            PathLockRegistry.lockForKey( "/x/a/./b" ) );
        assertSame(
            PathLockRegistry.lockForKey( "/x/a/b" ),
            PathLockRegistry.lockForKey( "/x//a/b" ) );
    }

    @Test
    public void returnedLocksAreUsable()
        throws Exception
    {
        ReentrantLock lock = PathLockRegistry.lockFor( base.resolve( "artifact.jar" ) );
        assertNotNull( lock );
        lock.lock();
        try
        {
            // a ReentrantLock is reacquirable by its owner; exclusion can only be observed
            // from another thread
            assertFalse( "another thread must not acquire the lock while it is held",
                         tryLockFromOtherThread( lock ) );
        }
        finally
        {
            lock.unlock();
        }
    }

    private static boolean tryLockFromOtherThread( final ReentrantLock lock )
        throws InterruptedException
    {
        final java.util.concurrent.atomic.AtomicBoolean acquired = new java.util.concurrent.atomic.AtomicBoolean( false );
        Thread other = new Thread( () -> acquired.set( lock.tryLock() ) );
        other.start();
        other.join();
        return acquired.get();
    }

    @Test
    public void relativePathsAreAccepted()
    {
        // callers may hand in a relative path; it must still produce a lock
        assertNotNull( PathLockRegistry.lockFor( Paths.get( "relative", "to", "cwd" ) ) );
    }
}