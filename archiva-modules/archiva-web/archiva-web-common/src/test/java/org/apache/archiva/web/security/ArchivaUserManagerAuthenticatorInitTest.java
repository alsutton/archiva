package org.apache.archiva.web.security;

/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

import org.apache.archiva.admin.model.RepositoryAdminException;
import org.apache.archiva.admin.model.beans.RedbackRuntimeConfiguration;
import org.apache.archiva.admin.model.runtime.RedbackRuntimeConfigurationAdmin;
import org.apache.archiva.redback.authentication.AuthenticationException;
import org.apache.archiva.redback.authentication.PasswordBasedAuthenticationDataSource;
import org.apache.archiva.redback.users.UserManager;
import org.apache.archiva.redback.users.UserNotFoundException;
import org.junit.Test;
import org.springframework.context.ApplicationContext;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * What the Archiva user manager authenticator does when its user stores cannot be assembled: it says
 * so, once, at startup - instead of logging and carrying on with no stores, which turned every later
 * login into a {@link NullPointerException} and every operator into a detective.
 *
 * <p>
 * Three contracts are pinned here: an unreadable configuration fails {@code initialize()} loudly with
 * the cause attached; a failed initialization leaves no half-built manager list behind; and a login
 * against an authenticator that never initialized is refused with a clear reason rather than a stray
 * NPE.
 *
 * @see <a href="https://github.com/alsutton/archiva/issues/102">issue #102</a>
 */
public class ArchivaUserManagerAuthenticatorInitTest
{
    private static final String USERNAME = "payroll-clerk";

    /**
     * A configuration the admin layer cannot read: initialize() must not swallow this.
     */
    @Test
    public void anUnreadableConfigurationFailsInitializationLoudly()
        throws Exception
    {
        ArchivaUserManagerAuthenticator authenticator = new ArchivaUserManagerAuthenticator();
        inject( authenticator, "redbackRuntimeConfigurationAdmin",
                failingAdmin( new RepositoryAdminException( "configuration store is unreadable" ) ) );

        try
        {
            authenticator.initialize();
            fail( "initialize() accepted a configuration it could not read" );
        }
        catch ( AuthenticationException e )
        {
            assertSame( "the real cause was dropped", RepositoryAdminException.class, e.getCause().getClass() );
        }
    }

    /**
     * The all-or-nothing rule: the second store is missing, so the first one must not be left behind
     * as a half-built list - and the login that follows must be refused with the authenticator's
     * reason, not a {@link NullPointerException} from iterating null.
     */
    @Test
    public void aFailedInitializationLeavesNoHalfBuiltManagers()
        throws Exception
    {
        ArchivaUserManagerAuthenticator authenticator = new ArchivaUserManagerAuthenticator();
        inject( authenticator, "redbackRuntimeConfigurationAdmin", adminWithImpls( "jpa", "memory" ) );
        inject( authenticator, "applicationContext", contextWith( "jpa" ) );

        try
        {
            authenticator.initialize();
            fail( "initialize() accepted a configuration whose second store does not exist" );
        }
        catch ( AuthenticationException | IllegalStateException expected )
        {
            // refused at startup - either the wrapped configuration failure or the missing bean -
            // which is the point; what must not happen is a half-built list behind it
        }

        try
        {
            authenticator.authenticate( new PasswordBasedAuthenticationDataSource( USERNAME, "any" ) );
            fail( "a login was attempted against an authenticator with no stores" );
        }
        catch ( AuthenticationException e )
        {
            assertTrue( "the refusal did not say why: " + e.getMessage(),
                        String.valueOf( e.getMessage() ).contains( "not initialized" ) );
        }
    }

    /**
     * The null guard on its own: an authenticator that was never initialized refuses logins with its
     * own reason instead of an NPE from the store loop.
     */
    @Test
    public void aLoginBeforeInitializationIsRefusedWithAClearReason()
        throws Exception
    {
        ArchivaUserManagerAuthenticator authenticator = new ArchivaUserManagerAuthenticator();

        try
        {
            authenticator.authenticate( new PasswordBasedAuthenticationDataSource( USERNAME, "any" ) );
            fail( "an uninitialized authenticator accepted a login attempt" );
        }
        catch ( AuthenticationException e )
        {
            assertTrue( "the refusal did not say why: " + e.getMessage(),
                        String.valueOf( e.getMessage() ).contains( "not initialized" ) );
        }
        catch ( NullPointerException npe )
        {
            fail( "the authenticator NPE'd on the store loop instead of refusing: " + npe );
        }
    }

    /**
     * The fix kept honest: when the stores assemble, initialize() populates them and a login reaches
     * the store it was configured with. Here the store does not know the principal, so the answer is
     * an ordinary refusal - the point is that no store loop was skipped and nothing blew up.
     */
    @Test
    public void aSuccessfulInitializationWiresTheStores()
        throws Exception
    {
        ArchivaUserManagerAuthenticator authenticator = new ArchivaUserManagerAuthenticator();
        List<String> storeCalls = new ArrayList<>();
        inject( authenticator, "redbackRuntimeConfigurationAdmin", adminWithImpls( "jpa" ) );
        inject( authenticator, "applicationContext", contextReturning( "jpa", recordingManager( storeCalls ) ) );

        authenticator.initialize();

        assertTrue( "the authenticator does not say it is valid after a good initialization",
                    authenticator.isValid() );

        authenticator.authenticate( new PasswordBasedAuthenticationDataSource( USERNAME, "any" ) );

        assertTrue( "the login never reached the configured store: " + storeCalls,
                    storeCalls.contains( "findUser" ) );
    }

    // ---------------------------------------------------------------------------------------------
    // the pieces
    // ---------------------------------------------------------------------------------------------

    /** An admin layer that hands out exactly the configured store ids, or fails the whole read. */
    private RedbackRuntimeConfigurationAdmin adminWithImpls( String... impls )
    {
        return (RedbackRuntimeConfigurationAdmin) Proxy.newProxyInstance( getClass().getClassLoader(),
                                                                          new Class<?>[] {
                                                                              RedbackRuntimeConfigurationAdmin.class },
                                                                          ( proxy, method, args ) -> {
            if ( "getRedbackRuntimeConfiguration".equals( method.getName() ) )
            {
                RedbackRuntimeConfiguration configuration = new RedbackRuntimeConfiguration();
                configuration.setUserManagerImpls( new ArrayList<>( Arrays.asList( impls ) ) );
                return configuration;
            }
            return fallback( method.getName() );
        } );
    }

    /** An admin layer that cannot read its own configuration. */
    private RedbackRuntimeConfigurationAdmin failingAdmin( RepositoryAdminException failure )
    {
        return (RedbackRuntimeConfigurationAdmin) Proxy.newProxyInstance( getClass().getClassLoader(),
                                                                          new Class<?>[] {
                                                                              RedbackRuntimeConfigurationAdmin.class },
                                                                          ( proxy, method, args ) -> {
            throw failure;
        } );
    }

    /** A context that has the named store and throws on every other bean it is asked for. */
    private ApplicationContext contextWith( String availableBeanId )
    {
        return contextReturning( availableBeanId, recordingManager( new ArrayList<>() ) );
    }

    /** A context that hands out one store under {@code userManager#<beanId>} and nothing else. */
    private ApplicationContext contextReturning( String beanId, UserManager manager )
    {
        return (ApplicationContext) Proxy.newProxyInstance( getClass().getClassLoader(),
                                                            new Class<?>[] { ApplicationContext.class },
                                                            ( proxy, method, args ) -> {
            if ( "getBean".equals( method.getName() ) && args != null && args.length == 2 )
            {
                if ( ( "userManager#" + beanId ).equals( args[0] ) )
                {
                    return manager;
                }
                throw new IllegalStateException( "no such bean: " + args[0] );
            }
            return fallback( method.getName() );
        } );
    }

    /** A store that records being asked and knows no one, so every login is an ordinary refusal. */
    private UserManager recordingManager( List<String> calls )
    {
        return (UserManager) Proxy.newProxyInstance( getClass().getClassLoader(),
                                                     new Class<?>[] { UserManager.class }, ( proxy, method, args ) -> {
            calls.add( method.getName() );
            if ( "findUser".equals( method.getName() ) )
            {
                throw new UserNotFoundException( "no such user: " + USERNAME );
            }
            return fallback( method.getName() );
        } );
    }

    // ---------------------------------------------------------------------------------------------
    // plumbing
    // ---------------------------------------------------------------------------------------------

    /** The answer a fake gives when the test has not said: {@code false} for booleans, {@code null} for the rest. */
    private static Object fallback( String methodName )
    {
        return methodName.startsWith( "is" ) || methodName.startsWith( "has" ) ? Boolean.FALSE : null;
    }

    static void inject( Object target, String fieldName, Object value )
        throws Exception
    {
        Field field = field( target.getClass(), fieldName );
        field.setAccessible( true );
        field.set( target, value );
    }

    private static Field field( Class<?> type, String fieldName )
    {
        for ( Class<?> c = type; c != null; c = c.getSuperclass() )
        {
            try
            {
                return c.getDeclaredField( fieldName );
            }
            catch ( NoSuchFieldException e )
            {
                // it belongs to a superclass, and the loop will get there
            }
        }
        throw new AssertionError( Arrays.toString( type.getDeclaredFields() ) + " has no field " + fieldName );
    }
}