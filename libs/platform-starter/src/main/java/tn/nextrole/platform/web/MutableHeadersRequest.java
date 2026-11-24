package tn.nextrole.platform.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** A request whose headers can be replaced or removed before the rest of the chain reads them. */
public class MutableHeadersRequest extends HttpServletRequestWrapper {

    /** Lower-case name → values; an empty list hides the header. */
    private final Map<String, List<String>> overrides = new LinkedHashMap<>();

    public MutableHeadersRequest(HttpServletRequest request) {
        super(request);
    }

    public void set(String name, String value) {
        overrides.put(name.toLowerCase(Locale.ROOT), List.of(value));
    }

    public void remove(String name) {
        overrides.put(name.toLowerCase(Locale.ROOT), List.of());
    }

    @Override
    public String getHeader(String name) {
        List<String> values = overrides.get(name.toLowerCase(Locale.ROOT));
        if (values != null) {
            return values.isEmpty() ? null : values.getFirst();
        }
        return super.getHeader(name);
    }

    @Override
    public Enumeration<String> getHeaders(String name) {
        List<String> values = overrides.get(name.toLowerCase(Locale.ROOT));
        return values != null ? Collections.enumeration(values) : super.getHeaders(name);
    }

    @Override
    public Enumeration<String> getHeaderNames() {
        List<String> names = new ArrayList<>();
        Enumeration<String> original = super.getHeaderNames();
        while (original != null && original.hasMoreElements()) {
            String name = original.nextElement();
            if (!overrides.containsKey(name.toLowerCase(Locale.ROOT))) {
                names.add(name);
            }
        }
        overrides.forEach((name, values) -> {
            if (!values.isEmpty()) {
                names.add(name);
            }
        });
        return Collections.enumeration(names);
    }
}
