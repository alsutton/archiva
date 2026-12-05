package org.apache.archiva.web.api;

import org.apache.archiva.web.model.JavascriptLog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.function.Consumer;

@Service("javascriptLogger#default")
public class DefaultJavascriptLogger
    implements JavascriptLogger
{
    /**
     * Upper bound for a single remote log message. The endpoint accepts caller-supplied text
     * from any authenticated user; without a cap it is a disk-pressure vector (see #114).
     */
    private static final int MAX_MESSAGE_LENGTH = 4096;

    private Logger logger = LoggerFactory.getLogger( getClass() );

    @Override
    public Boolean trace( JavascriptLog javascriptLog )
    {
        log( javascriptLog, logger::trace );
        return Boolean.TRUE;
    }

    @Override
    public Boolean debug( JavascriptLog javascriptLog )
    {
        log( javascriptLog, logger::debug );
        return Boolean.TRUE;
    }

    @Override
    public Boolean info( JavascriptLog javascriptLog )
    {
        log( javascriptLog, logger::info );
        return Boolean.TRUE;
    }

    @Override
    public Boolean warn( JavascriptLog javascriptLog )
    {
        log( javascriptLog, logger::warn );
        return Boolean.TRUE;
    }

    @Override
    public Boolean error( JavascriptLog javascriptLog )
    {
        log( javascriptLog, logger::error );
        return Boolean.TRUE;
    }

    private void log( JavascriptLog javascriptLog, Consumer<String> sink )
    {
        if ( javascriptLog == null )
        {
            return;
        }
        String message = sanitize( javascriptLog.getMessage() );
        if ( message == null )
        {
            return;
        }
        // The caller-supplied logger name is deliberately ignored: this endpoint is reachable by
        // any authenticated user, and honoring it would let them write into any named logger
        // category — forging entries that look like they come from Archiva internals (see #114).
        // The only UI caller passes no name anyway; client-side logs belong to this service's
        // own category.
        sink.accept( message );
    }

    /**
     * Caps the message length and strips control characters, so a caller cannot forge extra log
     * lines (embedded newlines) or inject terminal escape sequences into console output
     * (see #114). Tabs are kept; carriage returns, newlines and the rest are dropped.
     */
    private static String sanitize( String message )
    {
        if ( message == null )
        {
            return null;
        }
        if ( message.length() > MAX_MESSAGE_LENGTH )
        {
            message = message.substring( 0, MAX_MESSAGE_LENGTH );
        }
        StringBuilder sanitized = new StringBuilder( message.length() );
        for ( int i = 0; i < message.length(); i++ )
        {
            char c = message.charAt( i );
            if ( !Character.isISOControl( c ) || c == '\t' )
            {
                sanitized.append( c );
            }
        }
        return sanitized.toString();
    }
}