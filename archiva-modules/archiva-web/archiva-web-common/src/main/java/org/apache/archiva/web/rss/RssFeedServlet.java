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
import com.rometools.rome.io.FeedException;
import com.rometools.rome.io.SyndFeedOutput;
import org.apache.archiva.metadata.repository.RepositorySessionFactory;
import org.apache.archiva.redback.authentication.AuthenticationException;
import org.apache.archiva.redback.authentication.AuthenticationResult;
import org.apache.archiva.redback.authorization.AuthorizationException;
import org.apache.archiva.redback.authorization.UnauthorizedException;
import org.apache.archiva.redback.integration.filter.authentication.HttpAuthenticator;
import org.apache.archiva.redback.policy.AccountLockedException;
import org.apache.archiva.redback.policy.MustChangePasswordException;
import org.apache.archiva.redback.system.SecuritySession;
import org.apache.archiva.redback.users.UserManager;
import org.apache.archiva.rss.processor.RssFeedProcessor;
import org.apache.archiva.security.AccessDeniedException;
import org.apache.archiva.security.ArchivaSecurityException;
import org.apache.archiva.security.PrincipalNotFoundException;
import org.apache.archiva.security.ServletAuthenticator;
import org.apache.archiva.security.UserRepositories;
import org.apache.archiva.security.common.ArchivaRoleConstants;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.context.support.WebApplicationContextUtils;

import javax.servlet.ServletConfig;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Servlet for handling rss feed requests.
 */
public class RssFeedServlet
    extends HttpServlet
{
    public static final String MIME_TYPE = "application/rss+xml; charset=UTF-8";

    private static final String COULD_NOT_GENERATE_FEED_ERROR = "Could not generate feed";

    private static final String COULD_NOT_AUTHENTICATE_USER = "Could not authenticate user";

    private static final String USER_NOT_AUTHORIZED = "User not authorized to access feed.";

    /**
     * The realm of the one Basic challenge this servlet sends. A constant on purpose: it used to be assembled
     * from the repository and artifact coordinates parsed out of the request path, which reflected
     * attacker-chosen text into the response header.
     */
    private static final String AUTH_REALM = "Archiva RSS Feeds";

    private Logger log = LoggerFactory.getLogger( RssFeedServlet.class );

    private WebApplicationContext wac;

    private UserRepositories userRepositories;

    private ServletAuthenticator servletAuth;

    private HttpAuthenticator httpAuth;

    private RssFeedProcessor newArtifactsprocessor;

    private RssFeedProcessor newVersionsprocessor;

    /**
     * FIXME: this could be multiple implementations and needs to be configured.
     */
    private RepositorySessionFactory repositorySessionFactory;

    @Override
    public void init( ServletConfig servletConfig )
        throws ServletException
    {
        super.init( servletConfig );
        wac = WebApplicationContextUtils.getRequiredWebApplicationContext( servletConfig.getServletContext() );
        userRepositories = wac.getBean( UserRepositories.class );
        servletAuth = wac.getBean( ServletAuthenticator.class );
        httpAuth = wac.getBean( "httpAuthenticator#basic", HttpAuthenticator.class );
        // TODO: what if there are other types?
        repositorySessionFactory = wac.getBean( "repositorySessionFactory", RepositorySessionFactory.class );

        newArtifactsprocessor = wac.getBean( "rssFeedProcessor#new-artifacts", RssFeedProcessor.class );
        newVersionsprocessor = wac.getBean( "rssFeedProcessor#new-versions", RssFeedProcessor.class );
    }

    @Override
    public void doGet( HttpServletRequest req, HttpServletResponse res )
        throws ServletException, IOException
    {


        String repoId = null;
        String groupId = null;
        String artifactId = null;

        String url = StringUtils.removeEnd( req.getRequestURL().toString(), "/" );

        if ( StringUtils.countMatches( StringUtils.substringAfter( url, "feeds/" ), "/" ) > 0 )
        {
            artifactId = StringUtils.substringAfterLast( url, "/" );
            groupId = StringUtils.substringBeforeLast( StringUtils.substringAfter( url, "feeds/" ), "/" );
            groupId = StringUtils.replaceChars( groupId, '/', '.' );
        }
        else if ( StringUtils.countMatches( StringUtils.substringAfter( url, "feeds/" ), "/" ) == 0 )
        {
            // we receive feeds?babla=ded which is not correct
            if ( StringUtils.countMatches( url, "feeds?" ) > 0 )
            {
                res.sendError( HttpServletResponse.SC_BAD_REQUEST, "Invalid request url." );
                return;
            }
            repoId = StringUtils.substringAfterLast( url, "/" );
        }
        else
        {
            res.sendError( HttpServletResponse.SC_BAD_REQUEST, "Invalid request url." );
            return;
        }

        RssFeedProcessor processor = null;

        try
        {
            Map<String, String> map = new HashMap<>();
            SyndFeed feed = null;

            List<String> readableRepos = readableRepositories( req, repoId, groupId, artifactId );

            if ( !readableRepos.isEmpty() )
            {
                if ( repoId != null )
                {
                    // new artifacts in repo feed request
                    processor = newArtifactsprocessor;
                    map.put( RssFeedProcessor.KEY_REPO_ID, repoId );
                }
                else if ( ( groupId != null ) && ( artifactId != null ) )
                {
                    // new versions of artifact feed request: the artifact may live in several repositories,
                    // so the ones this caller may read are handed to the processor instead of letting it
                    // decide for itself
                    processor = newVersionsprocessor;
                    map.put( RssFeedProcessor.KEY_GROUP_ID, groupId );
                    map.put( RssFeedProcessor.KEY_ARTIFACT_ID, artifactId );
                    map.put( RssFeedProcessor.KEY_REPO_IDS, StringUtils.join( readableRepos, "," ) );
                }
            }
            else
            {
                res.sendError( HttpServletResponse.SC_UNAUTHORIZED, USER_NOT_AUTHORIZED );
                return;
            }

            feed = processor.process( map );

            if ( feed == null )
            {
                res.sendError( HttpServletResponse.SC_NO_CONTENT, "No information available." );
                return;
            }

            res.setContentType( MIME_TYPE );

            if ( repoId != null )
            {
                feed.setLink( req.getRequestURL().toString() );
            }
            else if ( ( groupId != null ) && ( artifactId != null ) )
            {
                feed.setLink( req.getRequestURL().toString() );
            }

            SyndFeedOutput output = new SyndFeedOutput();
            output.output( feed, res.getWriter() );
        }
        catch ( AuthenticationException | AccountLockedException | MustChangePasswordException e )
        {
            // Unknown username, wrong password, locked account, password change due: every way the credentials
            // can fail answers with the same challenge and the same message, so the feed URL cannot be probed
            // to tell which usernames exist.
            log.debug( COULD_NOT_AUTHENTICATE_USER, e );
            challenge( res );
            res.sendError( HttpServletResponse.SC_UNAUTHORIZED, COULD_NOT_AUTHENTICATE_USER );
        }
        catch ( FeedException ex )
        {
            log.debug( COULD_NOT_GENERATE_FEED_ERROR, ex );
            res.sendError( HttpServletResponse.SC_INTERNAL_SERVER_ERROR, COULD_NOT_GENERATE_FEED_ERROR );
        }
        catch ( UnauthorizedException e )
        {
            log.debug( e.getMessage() );
            challenge( res );
            res.sendError( HttpServletResponse.SC_UNAUTHORIZED, USER_NOT_AUTHORIZED );
        }
    }

    /**
     * The one challenge this servlet sends: a fixed realm, never one assembled from the request URL.
     */
    private void challenge( HttpServletResponse res )
    {
        res.setHeader( "WWW-Authenticate", "Basic realm=\"" + AUTH_REALM + "\"" );
    }

    /**
     * The repositories this request may read.
     *
     * <p>
     * Scoping follows the principal redback vouches for, never a username decoded off the {@code Authorization}
     * header beforehand: the authenticator parses the header and checks the password before any repository list
     * is consulted, and every failed credential leaves through the same exception, so the response cannot be
     * used to tell an unknown username from a wrong password. A caller that carries no credentials at all is
     * the guest (MRM-911) and is scoped through the session-free guest check.
     * </p>
     *
     * @param req
     * @param repositoryId
     * @param groupId
     * @param artifactId
     * @return the repositories the requester may read for this feed, empty if the request carries nothing
     *         this servlet can decide about; otherwise never empty - {@link UnauthorizedException} when there
     *         is nothing to read
     * @throws UnauthorizedException if the requester may read none of the repositories in scope
     */
    private List<String> readableRepositories( HttpServletRequest req, String repositoryId, String groupId,
                                               String artifactId )
        throws AuthenticationException, AccountLockedException, MustChangePasswordException, UnauthorizedException
    {
        if ( repositoryId == null && ( groupId == null || artifactId == null ) )
        {
            return Collections.emptyList();
        }

        // One authentication pass per request, made by redback from the credentials the request carries. It
        // throws for credentials that fail - unknown user, wrong password alike - and answers null when the
        // request carries none.
        AuthenticationResult result = httpAuth.getAuthenticationResult( req, null );

        boolean authenticated;

        try
        {
            servletAuth.isAuthenticated( req, result );
            authenticated = true;
        }
        catch ( AuthenticationException e )
        {
            // Nothing to authenticate, or nothing redback accepts: the caller is the guest.
            authenticated = false;
        }

        if ( !authenticated )
        {
            return guestReadableRepositories( repositoryId );
        }

        // The session an authenticated request already has is fetched, never created here: redback put the
        // SecuritySession into it while authenticating, and a caller with no credentials never reaches this
        // point, so an anonymous scraper cannot make the servlet mint sessions for it.
        HttpSession session = req.getSession( false );
        SecuritySession securitySession = session != null ? httpAuth.getSecuritySession( session ) : null;

        List<String> candidates;

        if ( repositoryId != null )
        {
            candidates = Collections.singletonList( repositoryId );
        }
        else if ( result.getPrincipal() != null )
        {
            // The authenticated principal's own observable repositories - the list the user store answers for
            // the username redback vouched for, never for a username off the wire.
            candidates = getObservableRepos( result.getPrincipal() );
        }
        else
        {
            candidates = Collections.emptyList();
        }

        List<String> readable = new ArrayList<>();

        for ( String repoId : candidates )
        {
            try
            {
                if ( securitySession != null
                    && servletAuth.isAuthorized( req, securitySession, repoId,
                                                 ArchivaRoleConstants.OPERATION_READ_REPOSITORY ) )
                {
                    readable.add( repoId );
                }
            }
            catch ( AuthorizationException | UnauthorizedException e )
            {
                log.debug( "Not authorized for repoId: {}", repoId );
            }
        }

        if ( readable.isEmpty() )
        {
            throw new UnauthorizedException( "Access denied." );
        }

        return readable;
    }

    /**
     * The repositories a caller with no credentials may read: the guest's own observable ones, checked through
     * the session-free guest authorization overload (MRM-911). Nothing here touches an HTTP session.
     */
    private List<String> guestReadableRepositories( String repositoryId )
        throws UnauthorizedException
    {
        List<String> candidates;

        if ( repositoryId != null )
        {
            candidates = Collections.singletonList( repositoryId );
        }
        else
        {
            candidates = getObservableRepos( UserManager.GUEST_USERNAME );
        }

        List<String> readable = new ArrayList<>();

        for ( String repoId : candidates )
        {
            try
            {
                if ( servletAuth.isAuthorized( UserManager.GUEST_USERNAME, repoId,
                                               ArchivaRoleConstants.OPERATION_READ_REPOSITORY ) )
                {
                    readable.add( repoId );
                }
            }
            catch ( UnauthorizedException e )
            {
                log.debug( "Guest not authorized for repoId: {}", repoId );
            }
        }

        if ( readable.isEmpty() )
        {
            throw new UnauthorizedException( "Access denied." );
        }

        return readable;
    }

    private List<String> getObservableRepos( String principal )
    {
        try
        {
            return userRepositories.getObservableRepositoryIds( principal );
        }
        catch ( PrincipalNotFoundException e )
        {
            log.warn( e.getMessage(), e );
        }
        catch ( AccessDeniedException e )
        {
            log.warn( e.getMessage(), e );
        }
        catch ( ArchivaSecurityException e )
        {
            log.warn( e.getMessage(), e );
        }

        return Collections.emptyList();
    }

}
