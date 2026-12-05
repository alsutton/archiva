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
import org.junit.Test;

import javax.ws.rs.core.Response;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;

/**
 * The mapper used to copy {@code e.getMessage()} into the HTTP reason phrase, reflecting internal
 * error text into the status line (see #103). The status code now maps to its canonical phrase;
 * the detail stays in the entity body, and every response carries the id the exception was logged
 * under server-side.
 */
public class ArchivaRestServiceExceptionMapperTest
{
    private final ArchivaRestServiceExceptionMapper mapper = new ArchivaRestServiceExceptionMapper();

    @Test
    public void serverErrorKeepsStatusCodeButNotTheMessageOnTheStatusLine()
        throws Exception
    {
        String internal = "org.apache.jackrabbit Oak QueryParseException near 'select //x'";
        ArchivaRestServiceException e =
            new ArchivaRestServiceException( internal, 500, new RuntimeException( "boom" ) );

        Response response = mapper.toResponse( e );

        assertEquals( 500, response.getStatus() );
        assertNotEquals( internal, response.getStatusInfo().getReasonPhrase() );
        assertNotNull( "every failure must carry the server-log correlation id",
                         response.getHeaderString( ArchivaRestServiceExceptionMapper.ERROR_ID_HEADER ) );
        // the body still carries the message: that is where clients and the UI read it
        ArchivaRestError body = (ArchivaRestError) response.getEntity();
        assertEquals( internal, body.getErrorMessage() );
    }

    @Test
    public void clientErrorKeepsItsStatusCodeAndCarriesTheCorrelationId()
        throws Exception
    {
        ArchivaRestServiceException e = new ArchivaRestServiceException( "Bad request detail", 400, null );

        Response response = mapper.toResponse( e );

        assertEquals( 400, response.getStatus() );
        assertNotEquals( "Bad request detail", response.getStatusInfo().getReasonPhrase() );
        assertNotNull( response.getHeaderString( ArchivaRestServiceExceptionMapper.ERROR_ID_HEADER ) );
        ArchivaRestError body = (ArchivaRestError) response.getEntity();
        assertEquals( "Bad request detail", body.getErrorMessage() );
    }
}