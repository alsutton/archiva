package org.apache.archiva.rest.v2.interceptor;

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

import org.apache.archiva.redback.authentication.AuthenticationResult;
import org.apache.archiva.redback.authentication.InvalidTokenException;
import org.apache.archiva.redback.authentication.TokenData;
import org.apache.archiva.redback.authentication.TokenManager;
import org.apache.archiva.redback.rest.services.RedbackAuthenticationThreadLocal;
import org.apache.archiva.redback.system.SecuritySystem;
import org.apache.archiva.redback.users.User;
import org.apache.archiva.redback.users.UserManager;
import org.apache.archiva.redback.users.UserManagerException;
import org.apache.archiva.redback.users.UserNotFoundException;
import org.apache.archiva.rest.api.v2.svc.ArchivaRestError;
import org.apache.archiva.rest.api.v2.svc.ErrorKeys;
import org.apache.cxf.message.Message;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import javax.servlet.http.HttpServletRequest;
import javax.ws.rs.container.ContainerRequestContext;
import javax.ws.rs.core.HttpHeaders;
import javax.ws.rs.core.Response;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * The Bearer authentication of the v2 REST API (MRM-110), exercised without a Spring context or a
 * CXF runtime: the interceptor is stood up by hand over a fake security system, a scripted token
 * manager, and a recording request context, and the tests watch what was authenticated, what was
 * challenged, and what the caller got back.
 *
 * <p>
 * The properties under test:
 * </p>
 *
 * <ul>
 * <li>a request without a Bearer header is left completely untouched - the Basic fallback in
 * {@code PermissionsInterceptor} keeps working as before;</li>
 * <li>every way a Bearer token can fail - undecryptable, expired, user gone - answers with the
 * same status, the same {@code WWW-Authenticate: Bearer} challenge and the same error key, so the
 * endpoint is not a probe for whether a username ever existed;</li>
 * <li>a valid token produces an {@link AuthenticationResult} in the CXF message (where
 * {@code PermissionsInterceptor} picks it up), carrying the user object the permissions check
 * authorizes with, and hands the same user to the audit thread local;</li>
 * <li>a user store failure is answered as a server error, not dressed up as a bad credential.</li>
 * </ul>
 */
public class BearerAuthInterceptorTest
{
    private static final String BEARER_CHALLENGE = "Bearer realm=\"archiva\"";

    private Map<Object, Object> messageStore;

    private FakeTokenManager tokenManager;

    private ScriptedUserManager userManager;

    private RecordingRequestContext requestContext;

    private TestableBearerAuthInterceptor interceptor;

    @Before
    public void setUp()
        throws Exception
    {
        messageStore = new HashMap<>();
        tokenManager = new FakeTokenManager();
        userManager = new ScriptedUserManager();
        requestContext = new RecordingRequestContext();

        interceptor = new TestableBearerAuthInterceptor( proxy( Message.class, messageRecordingHandler() ) );
        inject( interceptor, "securitySystem",
                proxy( SecuritySystem.class, securitySystemHandler() ) );
        inject( interceptor, "httpServletRequest",
                proxy( HttpServletRequest.class, servletRequestHandler() ) );
    }

    @After
    public void tearDown()
    {
        RedbackAuthenticationThreadLocal.set( null );
    }

    @Test
    public void aRequestWithoutCredentialsIsLeftCompletelyAlone()
    {
        requestContext.authorization = null;

        interceptor.filter( requestContext() );

        assertNull( "no header must not produce any response of its own", requestContext.aborted );
        assertEquals( "the token manager must not be touched", 0, tokenManager.decryptCalls );
        assertTrue( "nothing may be parked in the message", messageStore.isEmpty() );
        assertNull( RedbackAuthenticationThreadLocal.get() );
    }

    @Test
    public void basicCredentialsAreLeftToTheBasicFallback()
    {
        requestContext.authorization = "Basic "
                                       + Base64.getEncoder().encodeToString( "admin:admin".getBytes( StandardCharsets.UTF_8 ) );

        interceptor.filter( requestContext() );

        assertNull( requestContext.aborted );
        assertEquals( 0, tokenManager.decryptCalls );
        assertTrue( messageStore.isEmpty() );
    }

    @Test
    public void anUnrecognizedSchemeIsLeftAlone()
    {
        requestContext.authorization = "Negotiate some-negotiated-token";

        interceptor.filter( requestContext() );

        assertNull( requestContext.aborted );
        assertEquals( 0, tokenManager.decryptCalls );
    }

    @Test
    public void theBearerSchemeIsMatchedCaseInsensitively()
        throws Exception
    {
        tokenManager.data = new StubTokenData( "payroll-clerk", true );
        userManager.user = proxy( User.class, userHandler( "payroll-clerk" ) );
        requestContext.authorization = "bearer tok123";

        interceptor.filter( requestContext() );

        assertNull( requestContext.aborted );
        assertEquals( 1, tokenManager.decryptCalls );
        assertEquals( "the token itself, with the scheme stripped, is what gets decrypted", "tok123",
                      tokenManager.lastToken );
    }

    @Test
    public void anUndecryptableTokenIsChallenged()
    {
        tokenManager.failure = new InvalidTokenException( "The encrypted token has the wrong padding." );
        requestContext.authorization = "Bearer garbage";

        interceptor.filter( requestContext() );

        assertBearerChallenge( requestContext );
        assertTrue( "a rejected token must not leave an authentication behind", messageStore.isEmpty() );
        assertNull( RedbackAuthenticationThreadLocal.get() );
    }

    @Test
    public void anExpiredTokenIsChallengedTheSameWay()
    {
        tokenManager.data = new StubTokenData( "payroll-clerk", false );
        requestContext.authorization = "Bearer expired-token";

        interceptor.filter( requestContext() );

        assertBearerChallenge( requestContext );
        assertEquals( "the token was decrypted, so the expiry is what rejected it", 1, tokenManager.decryptCalls );
        assertTrue( messageStore.isEmpty() );
    }

    @Test
    public void aTokenForAGoneUserIsIndistinguishableFromAnInvalidToken()
        throws Exception
    {
        // First run: a tampered token - record exactly what comes back.
        tokenManager.failure = new InvalidTokenException( "tampered" );
        requestContext.authorization = "Bearer tampered-token";
        interceptor.filter( requestContext() );
        int invalidTokenStatus = requestContext.aborted.getStatus();
        String invalidTokenChallenge = requestContext.aborted.getHeaderString( HttpHeaders.WWW_AUTHENTICATE );
        String invalidTokenKey = errorKey( requestContext );

        // Second run: a well-formed, unexpired token whose user no longer exists.
        tokenManager = new FakeTokenManager();
        tokenManager.data = new StubTokenData( "ghost-user", true );
        userManager.failure = new UserNotFoundException( "User ghost-user not found" );
        requestContext = new RecordingRequestContext();
        requestContext.authorization = "Bearer valid-but-gone-token";
        rewire();
        interceptor.filter( requestContext() );

        assertEquals( "an unknown user must not be tellable apart from a bad token", invalidTokenStatus,
                      requestContext.aborted.getStatus() );
        assertEquals( invalidTokenChallenge, requestContext.aborted.getHeaderString( HttpHeaders.WWW_AUTHENTICATE ) );
        assertEquals( invalidTokenKey, errorKey( requestContext ) );
        assertTrue( messageStore.isEmpty() );
    }

    @Test
    public void aValidTokenAuthenticatesTheCallAndFeedsThePermissionsInterceptor()
        throws Exception
    {
        User user = proxy( User.class, userHandler( "payroll-clerk" ) );
        tokenManager.data = new StubTokenData( "payroll-clerk", true );
        userManager.user = user;
        requestContext.authorization = "Bearer good-token";

        interceptor.filter( requestContext() );

        assertNull( "a valid token must not be challenged", requestContext.aborted );

        AuthenticationResult result = (AuthenticationResult) messageStore.get( AuthenticationResult.class );
        assertNotNull( "PermissionsInterceptor reads the AuthenticationResult out of the message", result );
        assertTrue( result.isAuthenticated() );
        assertEquals( "payroll-clerk", result.getPrincipal() );
        assertNotNull( "PermissionsInterceptor authorizes with authenticationResult.getUser() - "
                          + "a null user there would NPE the permission check", result.getUser() );
        assertSame( "the authorized user is the token's user, as resolved from the store", user, result.getUser() );

        assertNotNull( "the audit thread local must carry the token's user, as in the v1 chain",
                       RedbackAuthenticationThreadLocal.get() );
        assertSame( user, RedbackAuthenticationThreadLocal.get().getUser() );
        assertEquals( "192.0.2.44", RedbackAuthenticationThreadLocal.get().getRemoteAddr() );
    }

    @Test
    public void aUserStoreFailureIsAServerErrorNotATokenChallenge()
    {
        tokenManager.data = new StubTokenData( "payroll-clerk", true );
        userManager.failure = new UserManagerException( "the user store is down" );
        requestContext.authorization = "Bearer good-token";

        interceptor.filter( requestContext() );

        assertNotNull( requestContext.aborted );
        assertEquals( Response.Status.INTERNAL_SERVER_ERROR.getStatusCode(), requestContext.aborted.getStatus() );
        assertNull( "a store failure must not send a credential challenge",
                    requestContext.aborted.getHeaderString( HttpHeaders.WWW_AUTHENTICATE ) );
        assertEquals( ErrorKeys.USER_MANAGER_ERROR, errorKey( requestContext ) );
        assertTrue( messageStore.isEmpty() );
    }

    @Test
    public void aBlankBearerTokenIsRejectedWithoutTouchingTheTokenManager()
    {
        requestContext.authorization = "Bearer    ";

        interceptor.filter( requestContext() );

        assertBearerChallenge( requestContext );
        assertEquals( 0, tokenManager.decryptCalls );
    }

    // ------------------------------------------------------------------------
    // harness
    // ------------------------------------------------------------------------

    private void assertBearerChallenge( RecordingRequestContext context )
    {
        assertNotNull( "the request must be aborted with a response", context.aborted );
        assertEquals( Response.Status.UNAUTHORIZED.getStatusCode(), context.aborted.getStatus() );
        assertEquals( "every authentication failure challenges with the one v2 Bearer scheme and realm",
                      BEARER_CHALLENGE, context.aborted.getHeaderString( HttpHeaders.WWW_AUTHENTICATE ) );
        assertTrue( "the error body must be a v2 ArchivaRestError",
                    context.aborted.getEntity() instanceof ArchivaRestError );
        assertEquals( ErrorKeys.NOT_AUTHENTICATED, errorKey( context ) );
    }

    private static String errorKey( RecordingRequestContext context )
    {
        ArchivaRestError error = (ArchivaRestError) context.aborted.getEntity();
        assertFalse( error.getErrorMessages().isEmpty() );
        return error.getErrorMessages().get( 0 ).getErrorKey();
    }

    /**
     * Re-points a fresh interceptor (over the replaced doubles) at the recorded message store.
     */
    private void rewire()
        throws Exception
    {
        interceptor = new TestableBearerAuthInterceptor( proxy( Message.class, messageRecordingHandler() ) );
        inject( interceptor, "securitySystem", proxy( SecuritySystem.class, securitySystemHandler() ) );
        inject( interceptor, "httpServletRequest", proxy( HttpServletRequest.class, servletRequestHandler() ) );
    }

    private ContainerRequestContext requestContext()
    {
        return proxy( ContainerRequestContext.class, requestContext );
    }

    private InvocationHandler messageRecordingHandler()
    {
        return ( p, m, a ) -> {
            switch ( m.getName() )
            {
                case "put":
                    messageStore.put( a[0], a[1] );
                    return null;
                case "get":
                    return messageStore.get( a[0] );
                default:
                    return defaultValue( m.getReturnType() );
            }
        };
    }

    private InvocationHandler securitySystemHandler()
    {
        return ( p, m, a ) -> {
            switch ( m.getName() )
            {
                case "getTokenManager":
                    return tokenManager;
                case "getUserManager":
                    return proxy( UserManager.class, userManager );
                default:
                    return defaultValue( m.getReturnType() );
            }
        };
    }

    private InvocationHandler servletRequestHandler()
    {
        return ( p, m, a ) -> "getRemoteAddr".equals( m.getName() ) ? "192.0.2.44" : defaultValue( m.getReturnType() );
    }

    private InvocationHandler userHandler( final String username )
    {
        return ( p, m, a ) -> {
            if ( "getUsername".equals( m.getName() ) )
            {
                return username;
            }
            if ( "toString".equals( m.getName() ) )
            {
                return "UserStub(" + username + ")";
            }
            return defaultValue( m.getReturnType() );
        };
    }

    /**
     * Stands in for redback's {@code tokenManager#jce}: hands out scripted token data or throws a
     * scripted decryption failure, and records what it was asked to decrypt.
     */
    private static class FakeTokenManager
        extends TokenManager
    {
        TokenData data;

        InvalidTokenException failure;

        String lastToken;

        int decryptCalls;

        @Override
        public TokenData decryptToken( String token )
            throws InvalidTokenException
        {
            decryptCalls++;
            lastToken = token;
            if ( failure != null )
            {
                throw failure;
            }
            return data;
        }
    }

    /**
     * Stands in for the user store: answers with a scripted user or throws a scripted failure.
     */
    private static class ScriptedUserManager
        implements InvocationHandler
    {
        User user;

        Exception failure;

        @Override
        public Object invoke( Object proxy, Method method, Object[] args )
            throws Throwable
        {
            if ( "findUser".equals( method.getName() ) )
            {
                if ( failure != null )
                {
                    throw failure;
                }
                return user;
            }
            return defaultValue( method.getReturnType() );
        }
    }

    /**
     * Records the scripted {@code Authorization} header and the abort response the interceptor sent.
     */
    private static class RecordingRequestContext
        implements InvocationHandler
    {
        String authorization;

        Response aborted;

        @Override
        public Object invoke( Object proxy, Method method, Object[] args )
        {
            switch ( method.getName() )
            {
                case "getHeaderString":
                    return authorization;
                case "abortWith":
                    aborted = (Response) args[0];
                    return null;
                default:
                    return defaultValue( method.getReturnType() );
            }
        }
    }

    private static class StubTokenData
        implements TokenData
    {
        private final String user;

        private final boolean valid;

        StubTokenData( String user, boolean valid )
        {
            this.user = user;
            this.valid = valid;
        }

        @Override
        public String getUser()
        {
            return user;
        }

        @Override
        public Date created()
        {
            return new Date( 0L );
        }

        @Override
        public Date validBefore()
        {
            long hour = 3600L * 1000L;
            return new Date( System.currentTimeMillis() + ( valid ? hour : -hour ) );
        }

        @Override
        public long getNonce()
        {
            return 42L;
        }

        @Override
        public boolean isValid()
        {
            return valid;
        }
    }

    /**
     * Overrides the CXF-message seam so the test can watch what the interceptor parked there.
     */
    private static class TestableBearerAuthInterceptor
        extends BearerAuthInterceptor
    {
        private final Message message;

        TestableBearerAuthInterceptor( Message message )
        {
            this.message = message;
        }

        @Override
        Message currentMessage()
        {
            return message;
        }
    }

    private static <T> T proxy( Class<T> iface, InvocationHandler handler )
    {
        return iface.cast( Proxy.newProxyInstance( BearerAuthInterceptorTest.class.getClassLoader(),
                                                   new Class<?>[] { iface }, handler ) );
    }

    private static Object defaultValue( Class<?> type )
    {
        if ( !type.isPrimitive() )
        {
            return null;
        }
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
        if ( type == double.class )
        {
            return 0d;
        }
        if ( type == float.class )
        {
            return 0f;
        }
        return null;
    }

    private static void inject( Object target, String fieldName, Object value )
        throws Exception
    {
        Class<?> type = target.getClass();
        while ( type != null )
        {
            try
            {
                Field field = type.getDeclaredField( fieldName );
                field.setAccessible( true );
                field.set( target, value );
                return;
            }
            catch ( NoSuchFieldException e )
            {
                type = type.getSuperclass();
            }
        }
        throw new NoSuchFieldException( fieldName + " not found on " + target.getClass() );
    }
}