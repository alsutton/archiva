package org.apache.archiva.web.rss;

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

import com.rometools.rome.feed.synd.SyndFeed;
import com.rometools.rome.feed.synd.SyndFeedImpl;
import com.rometools.rome.io.FeedException;
import org.apache.archiva.admin.model.beans.ManagedRepository;
import org.apache.archiva.redback.authentication.AuthenticationException;
import org.apache.archiva.redback.authentication.AuthenticationResult;
import org.apache.archiva.redback.authorization.AuthorizationException;
import org.apache.archiva.redback.authorization.UnauthorizedException;
import org.apache.archiva.redback.integration.filter.authentication.HttpAuthenticator;
import org.apache.archiva.redback.policy.AccountLockedException;
import org.apache.archiva.redback.policy.MustChangePasswordException;
import org.apache.archiva.redback.system.SecuritySession;
import org.apache.archiva.redback.users.User;
import org.apache.archiva.redback.users.UserManager;
import org.apache.archiva.rss.processor.RssFeedProcessor;
import org.apache.archiva.security.AccessDeniedException;
import org.apache.archiva.security.ArchivaSecurityException;
import org.apache.archiva.security.PrincipalNotFoundException;
import org.apache.archiva.security.ServletAuthenticator;
import org.apache.archiva.security.UserRepositories;
import org.apache.archiva.security.common.ArchivaRoleConstants;
import org.junit.Before;
import org.junit.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The scoping and challenge behaviour of {@link RssFeedServlet}, exercised without a Spring context: the servlet
 * is handed scripted doubles for the redback authenticator, the servlet authenticator and the repository list,
 * and the tests watch what the servlet asked, in what order, and what the caller got back.
 *
 * <p>
 * The properties under test (MRM-101):
 * </p>
 *
 * <ul>
 * <li>repository scoping follows the principal redback vouches for, never a username decoded off the
 * {@code Authorization} header beforehand;</li>
 * <li>every way credentials can fail - unknown username, wrong password, locked account - answers with the
 * same status, message and realm, so the feed URL is not a user-enumeration oracle;</li>
 * <li>the Basic challenge carries one fixed realm, never one assembled from the request URL;</li>
 * <li>a caller with no credentials is scoped as the guest through the session-free check and never gets the
 * servlet to mint an HTTP session.</li>
 * </ul>
 */
public class RssFeedServletAuthScopingTest
{
    private static final String ARTIFACT_FEED_URL = "/feeds/com.example.payroll/payroll-engine";

    private RssFeedServlet servlet;

    private RecordingHttpAuth httpAuth;

    private RecordingServletAuth servletAuth;

    private RecordingUserRepositories userRepositories;

    private RecordingFeedProcessor artifactsProcessor;

    private RecordingFeedProcessor versionsProcessor;

    @Before
    public void setUp()
        throws Exception
    {
        servlet = new RssFeedServlet();
        httpAuth = new RecordingHttpAuth();
        servletAuth = new RecordingServletAuth();
        userRepositories = new RecordingUserRepositories();
        artifactsProcessor = new RecordingFeedProcessor();
        versionsProcessor = new RecordingFeedProcessor();

        inject( servlet, "httpAuth", httpAuth );
        inject( servlet, "servletAuth", servletAuth );
        inject( servlet, "userRepositories", userRepositories );
        inject( servlet, "newArtifactsprocessor", artifactsProcessor );
        inject( servlet, "newVersionsprocessor", versionsProcessor );

        httpAuth.securitySession = stubSecuritySession();
    }

    @Test
    public void credentialFailuresAnswerIdenticallyAndNeverQueryRepositories()
        throws Exception
    {
        // Unknown username: the user store throws UserNotFoundException and redback normalizes it to this.
        httpAuth.failure = new AuthenticationException( "User name or password invalid." );
        MockHttpServletResponse unknownUser = serve( new MockHttpServletRequest( "GET", ARTIFACT_FEED_URL ) );

        // Existing username, wrong password: the same normalization, the same message - deliberately the very
        // exception text the unknown-user case produced, which is the whole point.
        httpAuth.failure = new AuthenticationException( "User name or password invalid." );
        MockHttpServletResponse wrongPassword = serve( new MockHttpServletRequest( "GET", ARTIFACT_FEED_URL ) );

        // Locked account: also a credential failure, also indistinguishable from the two above.
        httpAuth.failure = null;
        httpAuth.lockedFailure = new AccountLockedException( "Account locked", stubUser( "payroll-clerk" ) );
        MockHttpServletResponse locked = serve( new MockHttpServletRequest( "GET", ARTIFACT_FEED_URL ) );

        for ( MockHttpServletResponse res : Arrays.asList( unknownUser, wrongPassword, locked ) )
        {
            assertEquals( HttpServletResponse.SC_UNAUTHORIZED, res.getStatus() );
            assertEquals( "Could not authenticate user", res.getErrorMessage() );
            assertEquals( "Basic realm=\"Archiva RSS Feeds\"", res.getHeader( "WWW-Authenticate" ) );
        }

        assertTrue( "no repository list may be fetched before authentication has decided anything",
                    userRepositories.queries.isEmpty() );
    }

    @Test
    public void scopingFollowsTheAuthenticatedPrincipalNotTheHeaderUsername()
        throws Exception
    {
        httpAuth.result = new AuthenticationResult( true, "payroll-clerk", null );
        userRepositories.observable.put( "payroll-clerk", Arrays.asList( "internal-releases", "thirdparty" ) );
        userRepositories.observable.put( "ghost-user", Collections.singletonList( "ghost-private" ) );

        MockHttpServletRequest req = new MockHttpServletRequest( "GET", ARTIFACT_FEED_URL );
        req.addHeader( "Authorization", "Basic " + basic( "ghost-user:secret" ) );

        MockHttpServletResponse res = serve( req );

        assertEquals( HttpServletResponse.SC_OK, res.getStatus() );
        assertEquals( "the repository list is asked for the principal redback vouched for, never for the "
                          + "username off the wire",
                      Collections.singletonList( "payroll-clerk" ), userRepositories.queries );
        assertEquals( "one authentication pass per request, however many repositories are in scope", 1,
                      httpAuth.calls );

        Map<String, String> params = versionsProcessor.paramSets.get( 0 );
        assertEquals( "com.example.payroll", params.get( RssFeedProcessor.KEY_GROUP_ID ) );
        assertEquals( "payroll-engine", params.get( RssFeedProcessor.KEY_ARTIFACT_ID ) );
        assertEquals( "internal-releases,thirdparty", params.get( RssFeedProcessor.KEY_REPO_IDS ) );
        assertFalse( "a repository the authenticated principal cannot see must not leak in",
                     params.get( RssFeedProcessor.KEY_REPO_IDS ).contains( "ghost-private" ) );
    }

    @Test
    public void anonymousCallerIsScopedAsGuestWithoutCreatingASession()
        throws Exception
    {
        // Redback answers null when the request carries no credentials at all.
        httpAuth.result = null;
        userRepositories.observable.put( UserManager.GUEST_USERNAME,
                                         Collections.singletonList( "public-releases" ) );

        MockHttpServletRequest req = new MockHttpServletRequest( "GET", ARTIFACT_FEED_URL );
        MockHttpServletResponse res = serve( req );

        assertEquals( HttpServletResponse.SC_OK, res.getStatus() );
        assertNull( "the servlet must not mint a session for an anonymous scraper", req.getSession( false ) );
        assertEquals( "the guest is scoped through its own observable repositories",
                      Collections.singletonList( UserManager.GUEST_USERNAME ), userRepositories.queries );
        assertEquals( "the guest check is the session-free overload, for the read permission",
                      Collections.singletonList( UserManager.GUEST_USERNAME + ":public-releases:"
                                                    + ArchivaRoleConstants.OPERATION_READ_REPOSITORY ),
                      servletAuth.guestChecks );
        assertEquals( "public-releases", versionsProcessor.paramSets.get( 0 ).get( RssFeedProcessor.KEY_REPO_IDS ) );
    }

    @Test
    public void challengeRealmIsFixedAndNeverDerivedFromTheUrl()
        throws Exception
    {
        // An authenticated caller denied every repository in scope.
        httpAuth.result = new AuthenticationResult( true, "payroll-clerk", null );
        userRepositories.observable.put( "payroll-clerk", Collections.singletonList( "internal-releases" ) );
        servletAuth.sessionAuthorized = false;
        MockHttpServletResponse denied =
            serve( new MockHttpServletRequest( "GET", ARTIFACT_FEED_URL ) );

        assertEquals( HttpServletResponse.SC_UNAUTHORIZED, denied.getStatus() );
        assertEquals( "User not authorized to access feed.", denied.getErrorMessage() );
        assertEquals( "Basic realm=\"Archiva RSS Feeds\"", denied.getHeader( "WWW-Authenticate" ) );

        // A guest denied the only repository in scope.
        httpAuth.result = null;
        servletAuth.guestAuthorized = false;
        userRepositories.observable.put( UserManager.GUEST_USERNAME,
                                         Collections.singletonList( "public-releases" ) );
        MockHttpServletResponse guestDenied = serve( new MockHttpServletRequest( "GET", "/feeds/internal-thing" ) );

        assertEquals( HttpServletResponse.SC_UNAUTHORIZED, guestDenied.getStatus() );
        assertEquals( "User not authorized to access feed.", guestDenied.getErrorMessage() );
        assertEquals( "Basic realm=\"Archiva RSS Feeds\"", guestDenied.getHeader( "WWW-Authenticate" ) );

        // Nothing attacker-chosen leaks into any realm: no "Repository Archiva Managed <repoId>" and no
        // "Artifact <groupId>:<artifactId>" assembled from the request path.
        for ( MockHttpServletResponse res : Arrays.asList( denied, guestDenied ) )
        {
            String realm = res.getHeader( "WWW-Authenticate" );
            assertFalse( realm.contains( "payroll" ) );
            assertFalse( realm.contains( "com.example" ) );
            assertFalse( realm.contains( "internal-releases" ) );
            assertFalse( realm.contains( "internal-thing" ) );
        }
    }

    @Test
    public void artifactFeedServesTheAuthenticatedCallerScopedToReadableRepos()
        throws Exception
    {
        httpAuth.result = new AuthenticationResult( true, "payroll-clerk", null );
        userRepositories.observable.put( "payroll-clerk", Arrays.asList( "internal-releases", "thirdparty" ) );

        MockHttpServletResponse res = serve( new MockHttpServletRequest( "GET", ARTIFACT_FEED_URL ) );

        assertEquals( HttpServletResponse.SC_OK, res.getStatus() );
        assertEquals( "application/rss+xml; charset=UTF-8", res.getContentType() );
        assertEquals( "every candidate repository is checked against the authenticated session",
                      Arrays.asList( "internal-releases:" + ArchivaRoleConstants.OPERATION_READ_REPOSITORY,
                                     "thirdparty:" + ArchivaRoleConstants.OPERATION_READ_REPOSITORY ),
                      servletAuth.sessionChecks );
        Map<String, String> params = versionsProcessor.paramSets.get( 0 );
        assertEquals( "internal-releases,thirdparty", params.get( RssFeedProcessor.KEY_REPO_IDS ) );
        assertTrue( res.getContentAsString().contains( "<rss" ) );
    }

    @Test
    public void repoFeedServesTheRequestedRepoWithoutAPrincipalLookup()
        throws Exception
    {
        httpAuth.result = new AuthenticationResult( true, "payroll-clerk", null );

        MockHttpServletResponse res = serve( new MockHttpServletRequest( "GET", "/feeds/releases" ) );

        assertEquals( HttpServletResponse.SC_OK, res.getStatus() );
        assertTrue( "the repository feed names its repository; no observable-repository lookup is needed",
                    userRepositories.queries.isEmpty() );
        assertEquals( Collections.singletonList( "releases:" + ArchivaRoleConstants.OPERATION_READ_REPOSITORY ),
                      servletAuth.sessionChecks );
        assertEquals( "releases", artifactsProcessor.paramSets.get( 0 ).get( RssFeedProcessor.KEY_REPO_ID ) );
    }

    @Test
    public void deniedGuestIsChallengedWithoutCreatingASession()
        throws Exception
    {
        httpAuth.result = null;
        servletAuth.guestAuthorized = false;
        userRepositories.observable.put( UserManager.GUEST_USERNAME,
                                         Collections.singletonList( "public-releases" ) );

        MockHttpServletRequest req = new MockHttpServletRequest( "GET", ARTIFACT_FEED_URL );
        MockHttpServletResponse res = serve( req );

        assertEquals( HttpServletResponse.SC_UNAUTHORIZED, res.getStatus() );
        assertEquals( "User not authorized to access feed.", res.getErrorMessage() );
        assertNull( "even a denied guest must not get the servlet to mint a session", req.getSession( false ) );
    }

    private MockHttpServletResponse serve( MockHttpServletRequest req )
        throws Exception
    {
        MockHttpServletResponse res = new MockHttpServletResponse();
        servlet.doGet( req, res );
        return res;
    }

    private static String basic( String userPass )
    {
        return Base64.getEncoder().encodeToString( userPass.getBytes( StandardCharsets.UTF_8 ) );
    }

    private static User stubUser( final String username )
    {
        return (User) Proxy.newProxyInstance( RssFeedServletAuthScopingTest.class.getClassLoader(),
                                              new Class<?>[] { User.class },
                                              (proxy, method, args) -> {
                                                  if ( "getUsername".equals( method.getName() ) )
                                                  {
                                                      return username;
                                                  }
                                                  if ( "toString".equals( method.getName() ) )
                                                  {
                                                      return "UserStub(" + username + ")";
                                                  }
                                                  return null;
                                              } );
    }

    private static SecuritySession stubSecuritySession()
    {
        return (SecuritySession) Proxy.newProxyInstance( RssFeedServletAuthScopingTest.class.getClassLoader(),
                                                         new Class<?>[] { SecuritySession.class },
                                                         (proxy, method, args) -> {
                                                             if ( "isAuthenticated".equals( method.getName() ) )
                                                             {
                                                                 return Boolean.TRUE;
                                                             }
                                                             if ( "toString".equals( method.getName() ) )
                                                             {
                                                                 return "SecuritySessionStub";
                                                             }
                                                             return null;
                                                         } );
    }

    private static void inject( Object target, String fieldName, Object value )
        throws Exception
    {
        Field field = target.getClass().getDeclaredField( fieldName );
        field.setAccessible( true );
        field.set( target, value );
    }

    /**
     * Stands in for redback's {@code httpAuthenticator#basic}: it hands out a scripted authentication result or
     * throws a scripted credential failure, counts its invocations, and mirrors the real session behaviour - a
     * session is only touched when there is a result to deliver.
     */
    private static class RecordingHttpAuth
        extends HttpAuthenticator
    {
        AuthenticationResult result;

        AuthenticationException failure;

        AccountLockedException lockedFailure;

        MustChangePasswordException passwordChangeFailure;

        SecuritySession securitySession;

        int calls;

        @Override
        public void challenge( HttpServletRequest request, HttpServletResponse response, String realmName,
                               AuthenticationException exception )
        {
            // The servlet sends its own challenge; nothing to record here.
        }

        @Override
        public AuthenticationResult getAuthenticationResult( HttpServletRequest request,
                                                             HttpServletResponse response )
            throws AuthenticationException, AccountLockedException, MustChangePasswordException
        {
            calls++;

            if ( lockedFailure != null )
            {
                throw lockedFailure;
            }
            if ( passwordChangeFailure != null )
            {
                throw passwordChangeFailure;
            }
            if ( failure != null )
            {
                throw failure;
            }
            if ( result == null )
            {
                return null;
            }

            // The real authenticator parks the SecuritySession in an HTTP session it creates on demand.
            request.getSession( true );

            return result;
        }

        @Override
        public SecuritySession getSecuritySession( HttpSession httpSession )
        {
            return securitySession;
        }
    }

    /**
     * Mirrors {@code ArchivaServletAuthenticator}: no verdict is a denial, and denials are thrown, not returned.
     */
    private static class RecordingServletAuth
        implements ServletAuthenticator
    {
        boolean sessionAuthorized = true;

        boolean guestAuthorized = true;

        final List<String> sessionChecks = new ArrayList<>();

        final List<String> guestChecks = new ArrayList<>();

        @Override
        public boolean isAuthenticated( HttpServletRequest request, AuthenticationResult result )
            throws AuthenticationException, AccountLockedException, MustChangePasswordException
        {
            if ( result == null || !result.isAuthenticated() )
            {
                throw new AuthenticationException( "User Credentials Invalid" );
            }
            return true;
        }

        @Override
        public boolean isAuthorized( HttpServletRequest request, SecuritySession securitySession, String repositoryId,
                                     String permission )
            throws AuthorizationException, UnauthorizedException
        {
            sessionChecks.add( repositoryId + ":" + permission );
            if ( !sessionAuthorized )
            {
                throw new UnauthorizedException( "Access denied for repository " + repositoryId );
            }
            return true;
        }

        @Override
        public boolean isAuthorized( String principal, String repoId, String permission )
            throws UnauthorizedException
        {
            guestChecks.add( principal + ":" + repoId + ":" + permission );
            if ( !guestAuthorized )
            {
                throw new UnauthorizedException( "Access denied for repository " + repoId );
            }
            return true;
        }
    }

    /**
     * Records every principal the servlet asked the repository list about, and answers with a scripted map -
     * an unknown principal is not found, exactly like the real {@code DefaultUserRepositories}.
     */
    private static class RecordingUserRepositories
        implements UserRepositories
    {
        final Map<String, List<String>> observable = new HashMap<>();

        final List<String> queries = new ArrayList<>();

        @Override
        public List<String> getObservableRepositoryIds( String principal )
            throws PrincipalNotFoundException, AccessDeniedException, ArchivaSecurityException
        {
            queries.add( principal );
            List<String> repos = observable.get( principal );
            if ( repos == null )
            {
                throw new PrincipalNotFoundException( "Unable to find principal " + principal, null );
            }
            return new ArrayList<>( repos );
        }

        @Override
        public List<String> getManagableRepositoryIds( String principal )
            throws PrincipalNotFoundException, AccessDeniedException, ArchivaSecurityException
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public void createMissingRepositoryRoles( String repoId )
            throws ArchivaSecurityException
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean isAuthorizedToUploadArtifacts( String principal, String repoId )
            throws PrincipalNotFoundException, ArchivaSecurityException
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean isAuthorizedToDeleteArtifacts( String principal, String repoId )
            throws AccessDeniedException, ArchivaSecurityException
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<ManagedRepository> getAccessibleRepositories( String principal )
            throws ArchivaSecurityException, AccessDeniedException, PrincipalNotFoundException
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<ManagedRepository> getManagableRepositories( String principal )
            throws ArchivaSecurityException, AccessDeniedException, PrincipalNotFoundException
        {
            throw new UnsupportedOperationException();
        }
    }

    /**
     * Records the parameters each feed was built from and answers with a minimal but valid RSS 2.0 feed.
     */
    private static class RecordingFeedProcessor
        implements RssFeedProcessor
    {
        final List<Map<String, String>> paramSets = new ArrayList<>();

        @Override
        public SyndFeed process( Map<String, String> reqParams )
            throws FeedException
        {
            paramSets.add( new HashMap<>( reqParams ) );

            SyndFeedImpl feed = new SyndFeedImpl();
            feed.setFeedType( "rss_2.0" );
            feed.setTitle( "Archiva Test Feed" );
            feed.setDescription( "test feed" );
            feed.setLanguage( "en-us" );
            feed.setPublishedDate( new Date() );
            return feed;
        }
    }
}