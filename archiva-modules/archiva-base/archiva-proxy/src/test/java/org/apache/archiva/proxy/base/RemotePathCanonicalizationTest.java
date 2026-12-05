package org.apache.archiva.proxy.base;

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

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;

/**
 * The upstream URL is built from {@code remotePath} verbatim while local asset paths are
 * normalized, so dot segments or duplicate separators could make the fetch diverge from the
 * cache key and from what the whitelist/blacklist matched. Paths are canonicalized up front;
 * anything escaping the repository root through {@code ..} is refused.
 *
 * @see <a href="https://github.com/alsutton/archiva/issues/100">issue #100</a>
 */
public class RemotePathCanonicalizationTest
{
    @Test
    public void plainPathUnchanged()
        throws ProxyException
    {
        assertEquals( "org/apache/archiva/archiva/1.0/archiva-1.0.jar",
                      DefaultRepositoryProxyHandler.canonicalizeRemotePath( "org/apache/archiva/archiva/1.0/archiva-1.0.jar" ) );
    }

    @Test
    public void duplicateSeparatorsCollapse()
        throws ProxyException
    {
        assertEquals( "a/b.jar", DefaultRepositoryProxyHandler.canonicalizeRemotePath( "a//b.jar" ) );
        assertEquals( "a/b.jar", DefaultRepositoryProxyHandler.canonicalizeRemotePath( "a///b.jar" ) );
    }

    @Test
    public void dotSegmentsCollapse()
        throws ProxyException
    {
        assertEquals( "a/b.jar", DefaultRepositoryProxyHandler.canonicalizeRemotePath( "a/./b.jar" ) );
        assertEquals( "a/b.jar", DefaultRepositoryProxyHandler.canonicalizeRemotePath( "a/b/../b.jar" ) );
    }

    @Test
    public void leadingSlashPreserved()
        throws ProxyException
    {
        assertEquals( "/a/b.jar", DefaultRepositoryProxyHandler.canonicalizeRemotePath( "/a//./b.jar" ) );
    }

    @Test
    public void interiorParentSegmentsResolve()
        throws ProxyException
    {
        assertEquals( "a/b.jar", DefaultRepositoryProxyHandler.canonicalizeRemotePath( "a/c/../b.jar" ) );
        assertEquals( "a", DefaultRepositoryProxyHandler.canonicalizeRemotePath( "a/b/.." ) );
    }

    @Test
    public void escapingPathIsRefused()
    {
        assertRefused( "../../etc/passwd" );
        assertRefused( "/.." );
        assertRefused( "/a/../../b" );
        assertRefused( "a/../../../x" );
    }

    @Test
    public void emptyPathPassesThrough()
        throws ProxyException
    {
        assertEquals( "", DefaultRepositoryProxyHandler.canonicalizeRemotePath( "" ) );
        assertNull( DefaultRepositoryProxyHandler.canonicalizeRemotePath( null ) );
    }

    private static void assertRefused( String remotePath )
    {
        try
        {
            String result = DefaultRepositoryProxyHandler.canonicalizeRemotePath( remotePath );
            fail( "expected refusal for " + remotePath + " but got " + result );
        }
        catch ( ProxyException expected )
        {
            // ok
        }
    }
}