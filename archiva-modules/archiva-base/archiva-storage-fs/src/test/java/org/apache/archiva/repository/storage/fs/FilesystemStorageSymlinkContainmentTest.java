package org.apache.archiva.repository.storage.fs;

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

import org.apache.archiva.common.filelock.DefaultFileLockManager;
import org.apache.archiva.repository.storage.StorageAsset;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Containment of a {@link FilesystemStorage} is lexical on the raw path, so a symlink placed
 * inside a repository tree could redirect reads and writes outside of it. Asset paths are now
 * resolved through the deepest existing ancestor before the containment check; symlinks that
 * stay inside the repository still work (resolved), escaping or dangling ones are refused.
 *
 * @see <a href="https://github.com/alsutton/archiva/issues/106">issue #106</a>
 */
public class FilesystemStorageSymlinkContainmentTest
{
    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    private Path base;

    private Path outside;

    private FilesystemStorage storage;

    @Before
    public void setUp()
        throws IOException
    {
        base = temporaryFolder.newFolder( "repo" ).toPath();
        outside = Files.createDirectories( temporaryFolder.getRoot().toPath().resolve( "outside" ) );
        storage = new FilesystemStorage( base, new DefaultFileLockManager() );
    }

    @Test
    public void plainAssetStillWorks()
        throws IOException
    {
        Files.write( base.resolve( "plain.txt" ), "content".getBytes( StandardCharsets.UTF_8 ) );

        StorageAsset asset = storage.getAsset( "plain.txt" );
        assertTrue( asset.exists() );
        assertEquals( "content", readAll( asset.getReadStream() ) );
    }

    @Test
    public void lexicalTraversalStillRejected()
    {
        try
        {
            storage.getAsset( "../outside/secret.txt" );
            fail( "expected refusal for ../ traversal" );
        }
        catch ( IllegalArgumentException expected )
        {
            // ok
        }
    }

    @Test
    public void escapingSymlinkReadRejected()
        throws IOException
    {
        Files.write( outside.resolve( "secret.txt" ), "secret".getBytes( StandardCharsets.UTF_8 ) );
        Files.createSymbolicLink( base.resolve( "evil" ), outside );

        try
        {
            storage.getAsset( "evil/secret.txt" );
            fail( "expected refusal for symlink escaping the repository" );
        }
        catch ( IllegalArgumentException expected )
        {
            // ok
        }
    }

    @Test
    public void escapingSymlinkWriteRejected()
        throws IOException
    {
        Files.createSymbolicLink( base.resolve( "evil" ), outside );

        try
        {
            storage.addAsset( "evil/newfile.txt", false );
            fail( "expected refusal for write through escaping symlink" );
        }
        catch ( IllegalArgumentException expected )
        {
            // ok
        }
        assertFalse( "no file may be created outside the repository",
                     Files.exists( outside.resolve( "newfile.txt" ) ) );
    }

    @Test
    public void danglingSymlinkRejected()
        throws IOException
    {
        Files.createSymbolicLink( base.resolve( "dangling" ), outside.resolve( "nowhere" ) );

        try
        {
            storage.getAsset( "dangling" );
            fail( "expected refusal for dangling symlink" );
        }
        catch ( IllegalArgumentException expected )
        {
            // ok
        }
    }

    @Test
    public void containedSymlinkResolvedAndReadable()
        throws IOException
    {
        Path sub = Files.createDirectory( base.resolve( "sub" ) );
        Files.write( sub.resolve( "file.txt" ), "inside".getBytes( StandardCharsets.UTF_8 ) );
        Files.createSymbolicLink( base.resolve( "link" ), sub );

        StorageAsset asset = storage.getAsset( "link/file.txt" );
        assertTrue( asset.exists() );
        assertEquals( "inside", readAll( asset.getReadStream() ) );
        assertTrue( "the resolved asset path must stay under the repository",
                     asset.getFilePath().startsWith( base.toRealPath() ) );
    }

    @Test
    public void newAssetUnderRealizedDirectoryWorks()
        throws IOException
    {
        // a write target that does not exist yet must still resolve against real ancestors
        Path sub = Files.createDirectory( base.resolve( "sub" ) );
        StorageAsset asset = storage.addAsset( "sub/new.txt", false );
        assertTrue( asset.getFilePath().startsWith( sub.toRealPath() ) );
        assertFalse( "addAsset must not create the file itself", Files.exists( sub.resolve( "new.txt" ) ) );
    }

    private static String readAll( InputStream in )
        throws IOException
    {
        try ( InputStream stream = in )
        {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[ 512 ];
            int read;
            while ( ( read = stream.read( buffer ) ) != -1 )
            {
                out.write( buffer, 0, read );
            }
            return new String( out.toByteArray(), StandardCharsets.UTF_8 );
        }
    }
}