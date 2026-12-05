package org.apache.archiva.maven.repository.merge;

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

import org.apache.archiva.repository.RepositoryException;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

/**
 * The merger interpolates artifact paths taken from metadata records straight into
 * {@code Paths.get(repoPath, artifactPath)} calls that create directories and copy files.
 * Resolution now goes through a containment helper, so a poisoned or malformed metadata
 * record cannot turn a merge into an out-of-tree write.
 *
 * @see <a href="https://github.com/alsutton/archiva/issues/108">issue #108</a>
 */
public class Maven2RepositoryMergerContainmentTest
{
    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void normalArtifactPathResolvesUnderRoot()
        throws Exception
    {
        Path root = temporaryFolder.getRoot().toPath();
        Path resolved = Maven2RepositoryMerger.resolveInside( root, "org/apache/archiva/archiva/1.0/archiva-1.0.jar" );
        assertEquals( root.resolve( "org/apache/archiva/archiva/1.0/archiva-1.0.jar" ).normalize(), resolved );
    }

    @Test
    public void dotSegmentsCollapseInsideRoot()
        throws Exception
    {
        Path root = temporaryFolder.getRoot().toPath();
        Path resolved = Maven2RepositoryMerger.resolveInside( root, "a/./b/../c" );
        assertEquals( root.resolve( "a/c" ).normalize(), resolved );
    }

    @Test
    public void parentTraversalRefused()
        throws IOException
    {
        assertRefused( "../../evil" );
        assertRefused( "a/../../evil" );
        assertRefused( ".." );
        assertRefused( "a/b/../../.." );
    }

    @Test
    public void absolutePathRefused()
        throws IOException
    {
        assertRefused( "/etc/passwd" );
    }

    @Test
    public void relativeRootIsMadeAbsolute()
        throws Exception
    {
        // roots coming from configuration can be relative; they must be anchored before the check
        Path resolved = Maven2RepositoryMerger.resolveInside( Paths.get( "." ), "a/b.txt" );
        assertEquals( Paths.get( "." ).toAbsolutePath().normalize().resolve( "a/b.txt" ), resolved );
    }

    private void assertRefused( String artifactPath )
        throws IOException
    {
        try
        {
            Path resolved = Maven2RepositoryMerger.resolveInside( temporaryFolder.getRoot().toPath(), artifactPath );
            fail( "expected refusal for " + artifactPath + " but got " + resolved );
        }
        catch ( RepositoryException expected )
        {
            // ok
        }
    }
}