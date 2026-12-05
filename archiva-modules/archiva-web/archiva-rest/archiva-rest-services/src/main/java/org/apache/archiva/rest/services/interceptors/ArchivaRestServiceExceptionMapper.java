package org.apache.archiva.rest.services.interceptors;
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
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

import org.apache.archiva.rest.api.services.ArchivaRestServiceException;
import org.apache.archiva.rest.services.ArchivaRestError;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.ws.rs.core.Response;
import javax.ws.rs.ext.ExceptionMapper;
import javax.ws.rs.ext.Provider;
import java.util.UUID;

/**
 * @author Olivier Lamy
 * @since 1.4-M2
 */
@Provider
@Service( "archivaRestServiceExceptionMapper" )
public class ArchivaRestServiceExceptionMapper
    implements ExceptionMapper<ArchivaRestServiceException>
{
    private static final Logger log = LoggerFactory.getLogger( ArchivaRestServiceExceptionMapper.class );

    /**
     * Response header carrying the id the exception was logged under, so an operator can tie a
     * client report to the server-side stack trace.
     */
    public static final String ERROR_ID_HEADER = "X-Archiva-Error-Id";

    @Override
    public Response toResponse( final ArchivaRestServiceException e )
    {
        String errorId = UUID.randomUUID().toString();

        // Services routinely wrap and rethrow without logging (see #103), so without this the
        // stack trace never reaches the server log at all and 500s are undebuggable. Server
        // errors are logged in full; client errors are noise without their traces.
        if ( e.getHttpErrorCode() >= 500 )
        {
            log.error( "REST call failed [{}]: {}", errorId, e.getMessage(), e );
        }
        else
        {
            log.warn( "REST call rejected [{}]: {}", errorId, e.getMessage() );
        }

        ArchivaRestError restError = new ArchivaRestError( e );

        // The reason phrase used to carry e.getMessage(), reflecting internal error text (and
        // anything an exception message may contain) into the HTTP status line. The status code
        // maps to its canonical phrase instead; the error detail travels in the entity body,
        // where clients and the UI actually read it (see #103).
        return Response.status( e.getHttpErrorCode() ) //
            .header( ERROR_ID_HEADER, errorId ) //
            .entity( restError ) //
            .build();
    }
}