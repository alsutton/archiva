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
import org.apache.archiva.redback.rest.services.RedbackAuthenticationThreadLocal;
import org.apache.archiva.redback.rest.services.RedbackRequestInformation;
import org.apache.archiva.redback.system.SecuritySystem;
import org.apache.archiva.redback.users.User;
import org.apache.archiva.redback.users.UserManagerException;
import org.apache.archiva.redback.users.UserNotFoundException;
import org.apache.archiva.rest.api.v2.svc.ArchivaRestError;
import org.apache.archiva.rest.api.v2.svc.ArchivaRestServiceException;
import org.apache.archiva.rest.api.v2.svc.ErrorKeys;
import org.apache.archiva.rest.api.v2.svc.ErrorMessage;
import org.apache.cxf.jaxrs.utils.JAXRSUtils;
import org.apache.cxf.message.Message;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.inject.Inject;
import javax.inject.Named;
import javax.servlet.http.HttpServletRequest;
import javax.ws.rs.container.ContainerRequestContext;
import javax.ws.rs.container.ContainerRequestFilter;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.HttpHeaders;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import javax.ws.rs.ext.Provider;

/**
 * Bearer token authentication for the v2 Archiva REST API.
 *
 * <p>
 * The v2 server has referenced this interceptor by name since the v2 services were introduced
 * (MRM-110), but no bean was ever defined under that name, so the {@code v2.archiva} server could
 * never resolve its provider list. This is the bean the wiring always pointed at.
 * </p>
 *
 * <p>
 * The v2 wire convention is Bearer, not Basic: {@code DefaultMavenManagedRepositoryService} answers
 * its own authorization failures with {@code WWW-Authenticate: Bearer realm="archiva"}, and tokens
 * are redback's ({@link org.apache.archiva.redback.authentication.TokenManager}). A request that
 * carries an {@code Authorization: Bearer <token>} header is authenticated here:
 * </p>
 *
 * <ul>
 * <li>the token is decrypted through the security system's token manager; anything that cannot be
 * decrypted, or whose validity window has passed, is rejected;</li>
 * <li>the token's user must still exist in the user store; a token for a user that is gone is
 * rejected with exactly the same response as an undecryptable token, so the endpoint is not a
 * probe for whether a username ever existed;</li>
 * <li>on success the resulting {@link AuthenticationResult} is parked in the CXF message under
 * {@code AuthenticationResult.class}, which is where {@code PermissionsInterceptor} looks for it
 * before falling back to its own Basic authentication - so the {@code @RedbackAuthorization}
 * permissions on the v2 interfaces are then checked against the token's user, and the user object
 * is carried along because that interceptor authorizes with it directly.</li>
 * </ul>
 *
 * <p>
 * A request without a Bearer header is left untouched, so the Basic fallback in
 * {@code PermissionsInterceptor} keeps working exactly as before.
 * </p>
 */
@Service( "bearerAuthInterceptor#rest" )
@Provider
public class BearerAuthInterceptor
    implements ContainerRequestFilter
{
    private static final String BEARER_PREFIX = "Bearer ";

    /**
     * The same challenge {@code DefaultMavenManagedRepositoryService#checkAuthority} sends on its 401s,
     * so every authentication failure on the v2 API challenges with one scheme and one realm.
     */
    private static final String BEARER_CHALLENGE = "Bearer realm=\"archiva\"";

    private final Logger log = LoggerFactory.getLogger( BearerAuthInterceptor.class );

    @Inject
    @Named( "securitySystem" )
    private SecuritySystem securitySystem;

    @Context
    private HttpServletRequest httpServletRequest;

    @Override
    public void filter( ContainerRequestContext containerRequestContext )
    {
        String authorization = containerRequestContext.getHeaderString( HttpHeaders.AUTHORIZATION );
        if ( authorization == null
            || !authorization.regionMatches( true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length() ) )
        {
            // No bearer credentials on this request: leave it alone and let the basic
            // authentication fallback in PermissionsInterceptor do what it has always done.
            return;
        }

        String token = authorization.substring( BEARER_PREFIX.length() ).trim();
        if ( token.isEmpty() )
        {
            abort( containerRequestContext, ErrorKeys.NOT_AUTHENTICATED, Response.Status.UNAUTHORIZED.getStatusCode(),
                   true );
            return;
        }

        TokenData tokenData;
        try
        {
            tokenData = securitySystem.getTokenManager().decryptToken( token );
        }
        catch ( InvalidTokenException e )
        {
            // Malformed, tampered with, or not a token this server ever issued.
            log.debug( "Bearer token could not be decrypted: {}", e.getMessage() );
            abort( containerRequestContext, ErrorKeys.NOT_AUTHENTICATED, Response.Status.UNAUTHORIZED.getStatusCode(),
                   true );
            return;
        }

        if ( !tokenData.isValid() )
        {
            log.debug( "Bearer token for user {} expired {}", tokenData.getUser(), tokenData.validBefore() );
            abort( containerRequestContext, ErrorKeys.NOT_AUTHENTICATED, Response.Status.UNAUTHORIZED.getStatusCode(),
                   true );
            return;
        }

        User user;
        try
        {
            user = securitySystem.getUserManager().findUser( tokenData.getUser() );
        }
        catch ( UserNotFoundException e )
        {
            // Deliberately indistinguishable from the invalid-token cases above: the response
            // must not tell a probe whether the username carried by the token ever existed.
            log.debug( "Bearer token references unknown user {}", tokenData.getUser() );
            abort( containerRequestContext, ErrorKeys.NOT_AUTHENTICATED, Response.Status.UNAUTHORIZED.getStatusCode(),
                   true );
            return;
        }
        catch ( UserManagerException e )
        {
            // A user store failure is not a credential failure; do not pretend the token is bad.
            log.warn( "User manager failure while resolving bearer token user {}: {}", tokenData.getUser(),
                      e.getMessage() );
            abort( containerRequestContext, ErrorKeys.USER_MANAGER_ERROR,
                   Response.Status.INTERNAL_SERVER_ERROR.getStatusCode(), false );
            return;
        }

        AuthenticationResult authenticationResult = new AuthenticationResult( true, user.getUsername(), null );
        authenticationResult.setUser( user );
        currentMessage().put( AuthenticationResult.class, authenticationResult );

        if ( httpServletRequest != null )
        {
            // Same hand-off the v1 AuthenticationInterceptor makes, so audit information for
            // token-authenticated calls carries the user; threadLocalUserCleaner#rest clears it
            // once the response is done.
            RedbackAuthenticationThreadLocal.set(
                new RedbackRequestInformation( user, httpServletRequest.getRemoteAddr() ) );
        }
    }

    /**
     * Seam for tests: the current CXF message, as {@code PermissionsInterceptor} reads it.
     */
    Message currentMessage()
    {
        return JAXRSUtils.getCurrentMessage();
    }

    private void abort( ContainerRequestContext containerRequestContext, String errorKey, int httpErrorCode,
                        boolean challenge )
    {
        ArchivaRestServiceException exception =
            new ArchivaRestServiceException( ErrorMessage.of( errorKey ), httpErrorCode );
        Response.ResponseBuilder builder =
            Response.status( httpErrorCode ).type( MediaType.APPLICATION_JSON ).entity( new ArchivaRestError( exception ) );
        if ( challenge )
        {
            builder = builder.header( HttpHeaders.WWW_AUTHENTICATE, BEARER_CHALLENGE );
        }
        containerRequestContext.abortWith( builder.build() );
    }
}