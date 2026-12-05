package org.apache.archiva.rest.services;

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

import org.apache.archiva.admin.model.RepositoryCommonValidator;
import org.apache.archiva.admin.model.beans.ManagedRepository;
import org.apache.archiva.admin.model.managed.ManagedRepositoryAdmin;
import org.apache.archiva.rest.api.model.FileStatus;
import org.apache.archiva.rest.api.services.ArchivaRestServiceException;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * {@code getFileStatus} ({@code /managedRepositoriesService/fileLocationExists}) probed
 * {@code Files.exists} on the raw query parameter, which turned the admin-only endpoint into
 * an existence oracle for any path the server can see. The probe is now restricted to
 * locations under a configured managed repository; everything else reports "not exists"
 * without touching the filesystem. Malformed locations answer 400 instead of an unhandled 500.
 *
 * @see <a href="https://github.com/alsutton/archiva/issues/107">issue #107</a>
 */
public class ManagedRepositoriesServiceFileStatusScopeTest
{
    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    private Path repoRoot;

    private Path outsideRoot;

    private DefaultManagedRepositoriesService service;

    @Before
    public void setUp()
        throws Exception
    {
        repoRoot = temporaryFolder.newFolder( "repos" ).toPath().resolve( "internal" );
        Files.createDirectories( repoRoot );
        outsideRoot = temporaryFolder.getRoot().toPath().resolve( "outside" );
        Files.createDirectories( outsideRoot );

        service = new DefaultManagedRepositoriesService();
        inject( service, "repositoryCommonValidator", validator() );
        inject( service, "managedRepositoryAdmin", admin( repoWith( "internal", repoRoot.toString() ) ) );
    }

    @Test
    public void existingFileUnderConfiguredRepositoryIsReported()
        throws Exception
    {
        Files.write( repoRoot.resolve( "present.txt" ), new byte[] { 1 } );
        FileStatus status = service.getFileStatus( repoRoot.resolve( "present.txt" ).toString() );
        assertTrue( status.isExists() );
    }

    @Test
    public void missingFileUnderConfiguredRepositoryIsReported()
        throws Exception
    {
        FileStatus status = service.getFileStatus( repoRoot.resolve( "absent.txt" ).toString() );
        assertFalse( status.isExists() );
    }

    @Test
    public void existingFileOutsideAllConfiguredRepositoriesIsNotProbed()
        throws Exception
    {
        // the file genuinely exists on disk; the oracle must still answer "not exists"
        Files.write( outsideRoot.resolve( "secret.txt" ), new byte[] { 1 } );
        assertTrue( "test fixture must exist", Files.exists( outsideRoot.resolve( "secret.txt" ) ) );

        FileStatus status = service.getFileStatus( outsideRoot.resolve( "secret.txt" ).toString() );
        assertFalse( "locations outside configured repositories must not be probed", status.isExists() );
    }

    @Test
    public void directoryItselfCountsAsUnderRepository()
        throws Exception
    {
        FileStatus status = service.getFileStatus( repoRoot.toString() );
        assertTrue( status.isExists() );
    }

    @Test
    public void malformedLocationIsABadRequest()
        throws Exception
    {
        try
        {
            service.getFileStatus( "bad\u0000location" );
            fail( "expected a 400 for an unparseable location" );
        }
        catch ( ArchivaRestServiceException e )
        {
            assertEquals( 400, e.getHttpErrorCode() );
        }
    }

    @Test
    public void repositoryWithUnparseableLocationAuthorizesNothing()
        throws Exception
    {
        // replace the admin's repository list with one whose location cannot be parsed
        inject( service, "managedRepositoryAdmin", admin( repoWith( "broken", "bad\u0000root" ) ) );
        Files.write( outsideRoot.resolve( "secret.txt" ), new byte[] { 1 } );
        FileStatus status = service.getFileStatus( outsideRoot.resolve( "secret.txt" ).toString() );
        assertFalse( status.isExists() );
    }

    @Test
    public void noConfiguredRepositoriesMeansNothingIsProbed()
        throws Exception
    {
        inject( service, "managedRepositoryAdmin", admin() );
        Files.write( outsideRoot.resolve( "secret.txt" ), new byte[] { 1 } );
        FileStatus status = service.getFileStatus( outsideRoot.resolve( "secret.txt" ).toString() );
        assertFalse( status.isExists() );
    }

    // --- fixtures -----------------------------------------------------------

    private static ManagedRepository repoWith( String id, String location )
    {
        ManagedRepository repo = new ManagedRepository();
        repo.setId( id );
        repo.setLocation( location );
        return repo;
    }

    /** Validator fake: expression removal is identity (the tests use plain paths). */
    private static RepositoryCommonValidator validator()
    {
        return (RepositoryCommonValidator) Proxy.newProxyInstance(
            RepositoryCommonValidator.class.getClassLoader(),
            new Class<?>[] { RepositoryCommonValidator.class },
            ( proxy, method, args ) ->
            {
                if ( "removeExpressions".equals( method.getName() ) )
                {
                    return args[ 0 ];
                }
                throw new UnsupportedOperationException( method.getName() );
            } );
    }

    /** Admin fake: hands out the given repository list. */
    private static ManagedRepositoryAdmin admin( ManagedRepository... repos )
    {
        final List<ManagedRepository> list = repos.length == 0 ? Collections.<ManagedRepository>emptyList()
            : Arrays.asList( repos );
        return (ManagedRepositoryAdmin) Proxy.newProxyInstance(
            ManagedRepositoryAdmin.class.getClassLoader(),
            new Class<?>[] { ManagedRepositoryAdmin.class },
            ( proxy, method, args ) ->
            {
                if ( "getManagedRepositories".equals( method.getName() ) )
                {
                    return list;
                }
                throw new UnsupportedOperationException( method.getName() );
            } );
    }

    private static void inject( Object target, String fieldName, Object value )
        throws Exception
    {
        for ( Class<?> type = target.getClass(); type != null; type = type.getSuperclass() )
        {
            try
            {
                Field field = type.getDeclaredField( fieldName );
                field.setAccessible( true );
                field.set( target, value );
                return;
            }
            catch ( NoSuchFieldException expected )
            {
                // the fields are declared on the service and its base class
            }
        }
        throw new NoSuchFieldException( fieldName );
    }
}