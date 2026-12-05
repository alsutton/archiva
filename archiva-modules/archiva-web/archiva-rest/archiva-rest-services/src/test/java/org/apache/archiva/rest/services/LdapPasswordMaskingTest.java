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
import org.apache.archiva.admin.model.beans.CacheConfiguration;
import org.apache.archiva.admin.model.beans.RedbackRuntimeConfiguration;
import org.apache.archiva.admin.model.runtime.RedbackRuntimeConfigurationAdmin;
import org.apache.archiva.components.cache.Cache;
import org.apache.archiva.redback.common.ldap.connection.LdapConnection;
import org.apache.archiva.redback.common.ldap.connection.LdapConnectionConfiguration;
import org.apache.archiva.redback.common.ldap.connection.LdapConnectionFactory;
import org.apache.archiva.rest.api.v2.model.LdapConfiguration;
import org.apache.archiva.rest.v2.svc.DefaultSecurityConfigurationService;
import org.junit.Test;
import org.springframework.context.ApplicationContext;

import javax.ws.rs.core.Response;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The LDAP bind password never travels: reads hand out a mask instead of the credential, and a
 * mask - or a blank - coming back on a write means "keep what is stored".
 *
 * <p>
 * Before this, both REST generations returned the stored bind password to any caller who could read
 * the runtime configuration, and any client that round-tripped what it had just read would overwrite
 * the real credential with the read-back value. These tests pin both halves of the contract on both
 * generations: the mask goes out, the stored password survives a mask round-trip, and a genuinely
 * new password is still stored.
 *
 * @see <a href="https://github.com/alsutton/archiva/issues/111">issue #111</a>
 */
public class LdapPasswordMaskingTest
{
    private static final String STORED = "s3cr3t-bind-password";

    private static final String FRESH = "a-brand-new-password";

    private static final String MASK = org.apache.archiva.admin.model.beans.LdapConfiguration.MASKED_PASSWORD;

    // ---------------------------------------------------------------------------------------------
    // the v2 model: what a read hands out, and what a log line may print
    // ---------------------------------------------------------------------------------------------

    /**
     * A read replaces the stored credential with the mask - the client never sees the password.
     */
    @Test
    public void theV2ModelHandsOutTheMaskInsteadOfThePassword()
    {
        org.apache.archiva.admin.model.beans.LdapConfiguration stored = v1Ldap( STORED );

        LdapConfiguration read = LdapConfiguration.of( stored );

        assertEquals( "the stored password went out on a read", MASK, read.getBindPassword() );
        assertEquals( "the stored credential itself leaked", STORED, String.valueOf( stored.getPassword() ) );
    }

    /**
     * A store that was never given a password reads back as empty, not as the mask - there is nothing
     * to keep.
     */
    @Test
    public void theV2ModelReadsAnUnsetPasswordAsEmpty()
    {
        org.apache.archiva.admin.model.beans.LdapConfiguration stored = v1Ldap( null );

        LdapConfiguration read = LdapConfiguration.of( stored );

        assertEquals( "", read.getBindPassword() );
    }

    /**
     * The model's toString - the one that ends up in log lines - names neither the submitted value
     * nor the mask's contents, only whether a password is present at all.
     */
    @Test
    public void theV2ModelToStringNeverPrintsThePassword()
    {
        LdapConfiguration submitted = v2Ldap( FRESH );
        assertFalse( "toString printed the password: " + submitted, submitted.toString().contains( FRESH ) );
        assertTrue( "toString should still say a password is present: " + submitted,
                    submitted.toString().contains( "<set>" ) );

        LdapConfiguration unset = v2Ldap( null );
        assertFalse( "toString printed something for an unset password: " + unset,
                     unset.toString().contains( "<set>" ) );
        assertTrue( "toString should say the password is not set: " + unset, unset.toString().contains( "<not set>" ) );
    }

    // ---------------------------------------------------------------------------------------------
    // the v1 service: read masking and write preservation
    // ---------------------------------------------------------------------------------------------

    /**
     * The v1 runtime-configuration read masks the bind password before it is logged or returned.
     */
    @Test
    public void theV1ReadMasksTheStoredPassword()
        throws Exception
    {
        RecordingAdmin admin = new RecordingAdmin( v1Config( STORED ) );
        DefaultRedbackRuntimeConfigurationService service = new DefaultRedbackRuntimeConfigurationService();
        inject( service, "redbackRuntimeConfigurationAdmin", admin );

        RedbackRuntimeConfiguration read = service.getRedbackRuntimeConfiguration();

        assertEquals( "the v1 read handed out the stored password", MASK,
                      read.getLdapConfiguration().getPassword() );
        assertEquals( "masking reached through to the store", STORED,
                      admin.backing.getLdapConfiguration().getPassword() );
    }

    /**
     * A write that carries the mask - what a client gets when it round-trips what it read - keeps
     * the stored password instead of overwriting it with the mask.
     */
    @Test
    public void theV1WriteOfAMaskedPasswordKeepsTheStoredOne()
        throws Exception
    {
        assertEquals( STORED, writeRoundTrip( MASK ) );
    }

    /**
     * Same for a blank: an empty password field in the posted configuration means "unchanged".
     */
    @Test
    public void theV1WriteOfABlankPasswordKeepsTheStoredOne()
        throws Exception
    {
        assertEquals( STORED, writeRoundTrip( "" ) );
    }

    /**
     * And a genuinely new password is a new password: it is stored verbatim.
     */
    @Test
    public void theV1WriteOfANewPasswordStoresIt()
        throws Exception
    {
        assertEquals( FRESH, writeRoundTrip( FRESH ) );
    }

    // ---------------------------------------------------------------------------------------------
    // the v1 service: connection checks resolve the mask
    // ---------------------------------------------------------------------------------------------

    /**
     * A connection check submitted with the mask binds with the stored password: the UI can verify
     * the LDAP configuration without ever holding the credential.
     */
    @Test
    public void theV1CheckResolvesTheMaskToTheStoredPassword()
        throws Exception
    {
        List<LdapConnectionConfiguration> attempted = new ArrayList<>();
        DefaultRedbackRuntimeConfigurationService service = v1Service( new RecordingAdmin( v1Config( STORED ) ),
                                                                       recordingFactory( attempted ) );

        service.checkLdapConnection( v1Ldap( MASK ) );

        assertEquals( "the check did not try both the base and the groups DN", 2, attempted.size() );
        for ( LdapConnectionConfiguration config : attempted )
        {
            assertEquals( "the check bound with the mask instead of the stored password", STORED,
                          config.getPassword() );
        }
    }

    /**
     * A connection check submitted with a real password binds with that password - editing the
     * credential and testing it before saving still works.
     */
    @Test
    public void theV1CheckUsesASubmittedPasswordVerbatim()
        throws Exception
    {
        List<LdapConnectionConfiguration> attempted = new ArrayList<>();
        DefaultRedbackRuntimeConfigurationService service = v1Service( new RecordingAdmin( v1Config( STORED ) ),
                                                                       recordingFactory( attempted ) );

        service.checkLdapConnection( v1Ldap( FRESH ) );

        assertEquals( 2, attempted.size() );
        for ( LdapConnectionConfiguration config : attempted )
        {
            assertEquals( FRESH, config.getPassword() );
        }
    }

    // ---------------------------------------------------------------------------------------------
    // the v2 service: verification resolves the mask
    // ---------------------------------------------------------------------------------------------

    /**
     * The v2 LDAP verification resolves a mask - or a blank - to the stored password, for both the
     * base-DN and the groups-DN connection it tries.
     */
    @Test
    public void theV2VerifyResolvesTheMaskToTheStoredPassword()
        throws Exception
    {
        List<LdapConnectionConfiguration> attempted = new ArrayList<>();
        DefaultSecurityConfigurationService service = new DefaultSecurityConfigurationService();
        inject( service, "redbackRuntimeConfigurationAdmin", new RecordingAdmin( v1Config( STORED ) ) );
        inject( service, "ldapConnectionFactory", recordingFactory( attempted ) );

        Response response = service.verifyLdapConfiguration( v2Ldap( MASK ) );

        assertEquals( 200, response.getStatus() );
        assertEquals( "the verification did not try both DNs", 2, attempted.size() );
        for ( LdapConnectionConfiguration config : attempted )
        {
            assertEquals( "the verification bound with the mask instead of the stored password", STORED,
                          config.getPassword() );
        }
    }

    /**
     * A verification submitted with a real password uses it verbatim.
     */
    @Test
    public void theV2VerifyUsesASubmittedPasswordVerbatim()
        throws Exception
    {
        List<LdapConnectionConfiguration> attempted = new ArrayList<>();
        DefaultSecurityConfigurationService service = new DefaultSecurityConfigurationService();
        inject( service, "redbackRuntimeConfigurationAdmin", new RecordingAdmin( v1Config( STORED ) ) );
        inject( service, "ldapConnectionFactory", recordingFactory( attempted ) );

        service.verifyLdapConfiguration( v2Ldap( FRESH ) );

        assertEquals( 2, attempted.size() );
        for ( LdapConnectionConfiguration config : attempted )
        {
            assertEquals( FRESH, config.getPassword() );
        }
    }

    // ---------------------------------------------------------------------------------------------
    // the round trip the v1 write tests share
    // ---------------------------------------------------------------------------------------------

    /**
     * Posts a runtime configuration whose LDAP password is {@code submitted}, and returns the
     * password that actually reached the admin layer.
     */
    private String writeRoundTrip( String submitted )
        throws Exception
    {
        RecordingAdmin admin = new RecordingAdmin( v1Config( STORED ) );
        DefaultRedbackRuntimeConfigurationService service = new DefaultRedbackRuntimeConfigurationService();
        inject( service, "redbackRuntimeConfigurationAdmin", admin );
        inject( service, "applicationContext", emptyContext() );
        inject( service, "usersCache", noOpCache() );

        RedbackRuntimeConfiguration posted = v1Config( submitted );
        service.updateRedbackRuntimeConfiguration( posted );

        assertTrue( "the configuration never reached the admin layer", admin.updated != null );
        return admin.updated.getLdapConfiguration().getPassword();
    }

    // ---------------------------------------------------------------------------------------------
    // the pieces
    // ---------------------------------------------------------------------------------------------

    /** A v1 service with the collaborators these paths touch, and nothing else. */
    private DefaultRedbackRuntimeConfigurationService v1Service( RecordingAdmin admin,
                                                                 LdapConnectionFactory factory )
        throws Exception
    {
        DefaultRedbackRuntimeConfigurationService service = new DefaultRedbackRuntimeConfigurationService();
        inject( service, "redbackRuntimeConfigurationAdmin", admin );
        inject( service, "applicationContext", emptyContext() );
        inject( service, "usersCache", noOpCache() );
        inject( service, "ldapConnectionFactory", factory );
        return service;
    }

    /** An admin layer that serves one configuration and records whatever is posted to it. */
    private static final class RecordingAdmin
        implements RedbackRuntimeConfigurationAdmin
    {
        private final RedbackRuntimeConfiguration backing;

        private RedbackRuntimeConfiguration updated;

        private RecordingAdmin( RedbackRuntimeConfiguration backing )
        {
            this.backing = backing;
        }

        @Override
        public RedbackRuntimeConfiguration getRedbackRuntimeConfiguration()
            throws RepositoryAdminException
        {
            // the real admin hands out a fresh copy per call; so does this one
            RedbackRuntimeConfiguration copy = new RedbackRuntimeConfiguration();
            copy.setUserManagerImpls( new ArrayList<>( backing.getUserManagerImpls() ) );
            copy.setRbacManagerImpls( new ArrayList<>( backing.getRbacManagerImpls() ) );
            org.apache.archiva.admin.model.beans.LdapConfiguration ldap =
                new org.apache.archiva.admin.model.beans.LdapConfiguration();
            ldap.setHostName( backing.getLdapConfiguration().getHostName() );
            ldap.setPort( backing.getLdapConfiguration().getPort() );
            ldap.setBaseDn( backing.getLdapConfiguration().getBaseDn() );
            ldap.setBaseGroupsDn( backing.getLdapConfiguration().getBaseGroupsDn() );
            ldap.setContextFactory( backing.getLdapConfiguration().getContextFactory() );
            ldap.setBindDn( backing.getLdapConfiguration().getBindDn() );
            ldap.setPassword( backing.getLdapConfiguration().getPassword() );
            ldap.setAuthenticationMethod( backing.getLdapConfiguration().getAuthenticationMethod() );
            copy.setLdapConfiguration( ldap );
            return copy;
        }

        @Override
        public void updateRedbackRuntimeConfiguration( RedbackRuntimeConfiguration redbackRuntimeConfiguration )
            throws RepositoryAdminException
        {
            this.updated = redbackRuntimeConfiguration;
        }
    }

    /** A connection factory that records what it was asked to connect with, and hands out a quiet connection. */
    private LdapConnectionFactory recordingFactory( List<LdapConnectionConfiguration> attempted )
    {
        return (LdapConnectionFactory) Proxy.newProxyInstance( getClass().getClassLoader(),
                                                               new Class<?>[] { LdapConnectionFactory.class },
                                                               ( proxy, method, args ) -> {
            if ( "getConnection".equals( method.getName() ) && args != null && args.length == 1
                && args[0] instanceof LdapConnectionConfiguration )
            {
                attempted.add( (LdapConnectionConfiguration) args[0] );
                return (LdapConnection) Proxy.newProxyInstance( getClass().getClassLoader(),
                                                                new Class<?>[] { LdapConnection.class },
                                                                ( p, m, a ) -> m.getReturnType().isPrimitive()
                                                                    ? defaultValue( m.getReturnType() ) : null );
            }
            return method.getReturnType().isPrimitive() ? defaultValue( method.getReturnType() ) : null;
        } );
    }

    /** An application context whose bean-type lookups come up empty. */
    private ApplicationContext emptyContext()
    {
        return (ApplicationContext) Proxy.newProxyInstance( getClass().getClassLoader(),
                                                            new Class<?>[] { ApplicationContext.class },
                                                            ( proxy, method, args ) ->
                                                                "getBeansOfType".equals( method.getName() )
                                                                    ? Collections.emptyMap() : null );
    }

    /** A cache that accepts whatever it is told and forgets it. */
    @SuppressWarnings( "rawtypes" )
    private Cache noOpCache()
    {
        return (Cache) Proxy.newProxyInstance( getClass().getClassLoader(), new Class<?>[] { Cache.class },
                                               ( proxy, method, args ) -> null );
    }

    // ---------------------------------------------------------------------------------------------
    // fixtures
    // ---------------------------------------------------------------------------------------------

    /** A v1 runtime configuration with the given LDAP password and no user or RBAC managers. */
    private static RedbackRuntimeConfiguration v1Config( String ldapPassword )
    {
        RedbackRuntimeConfiguration configuration = new RedbackRuntimeConfiguration();
        configuration.setUserManagerImpls( new ArrayList<>() );
        configuration.setRbacManagerImpls( new ArrayList<>() );
        configuration.setUsersCacheConfiguration( new CacheConfiguration() );
        configuration.setLdapConfiguration( v1Ldap( ldapPassword ) );
        return configuration;
    }

    /** A v1 LDAP configuration wired enough for a connection check. */
    private static org.apache.archiva.admin.model.beans.LdapConfiguration v1Ldap( String password )
    {
        org.apache.archiva.admin.model.beans.LdapConfiguration ldap =
            new org.apache.archiva.admin.model.beans.LdapConfiguration();
        ldap.setHostName( "ldap.example.org" );
        ldap.setPort( 389 );
        ldap.setSsl( false );
        ldap.setBaseDn( "dc=example,dc=org" );
        ldap.setBaseGroupsDn( "ou=groups,dc=example,dc=org" );
        ldap.setContextFactory( "com.sun.jndi.ldap.LdapCtxFactory" );
        ldap.setBindDn( "cn=manager,dc=example,dc=org" );
        ldap.setPassword( password );
        ldap.setAuthenticationMethod( "simple" );
        ldap.setExtraProperties( new HashMap<>() );
        return ldap;
    }

    /** A v2 LDAP configuration wired enough for a verification. */
    private static LdapConfiguration v2Ldap( String bindPassword )
    {
        LdapConfiguration ldap = new LdapConfiguration();
        ldap.setHostName( "ldap.example.org" );
        ldap.setPort( 389 );
        ldap.setSslEnabled( false );
        ldap.setBaseDn( "dc=example,dc=org" );
        ldap.setGroupsBaseDn( "ou=groups,dc=example,dc=org" );
        ldap.setContextFactory( "com.sun.jndi.ldap.LdapCtxFactory" );
        ldap.setBindDn( "cn=manager,dc=example,dc=org" );
        ldap.setBindPassword( bindPassword );
        ldap.setAuthenticationMethod( "simple" );
        ldap.setProperties( new HashMap<>() );
        return ldap;
    }

    // ---------------------------------------------------------------------------------------------
    // plumbing
    // ---------------------------------------------------------------------------------------------

    private static Object defaultValue( Class<?> type )
    {
        if ( type == boolean.class )
        {
            return Boolean.FALSE;
        }
        if ( type == int.class )
        {
            return 0;
        }
        if ( type == long.class )
        {
            return 0L;
        }
        return null;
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