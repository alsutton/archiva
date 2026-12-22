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
 *  http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.FilterConfig;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;

/**
 * Adds baseline security headers to every response (see #91).
 *
 * <p>The repository area ({@code /repository/*}) shares the application origin with the admin
 * UI, and repository content is attacker-controllable by anyone with deploy rights. These
 * headers limit what a browser may do with whatever comes back:</p>
 *
 * <ul>
 *   <li>{@code X-Content-Type-Options: nosniff} — the browser must not second-guess the
 *       declared content type and render a body as HTML/SVG on its own.</li>
 *   <li>{@code X-Frame-Options: SAMEORIGIN} — the UI cannot be embedded by a foreign origin
 *       for clickjacking; same-origin embedding still works.</li>
 * </ul>
 *
 * <p>A Content-Security-Policy is deliberately not set here: the admin UI templates use inline
 * event handlers and {@code javascript:} URLs, so a strict policy breaks the console. It
 * belongs at the deployment/reverse-proxy level where the policy can be tuned per instance.</p>
 */
public class SecurityHeadersFilter
    implements Filter
{
    @Override
    public void init( FilterConfig filterConfig )
        throws ServletException
    {
        // nothing to configure
    }

    @Override
    public void doFilter( ServletRequest request, ServletResponse response, FilterChain chain )
        throws IOException, ServletException
    {
        if ( response instanceof HttpServletResponse )
        {
            HttpServletResponse httpResponse = (HttpServletResponse) response;
            httpResponse.setHeader( "X-Content-Type-Options", "nosniff" );
            httpResponse.setHeader( "X-Frame-Options", "SAMEORIGIN" );
        }
        chain.doFilter( request, response );
    }

    @Override
    public void destroy()
    {
        // nothing to release
    }
}