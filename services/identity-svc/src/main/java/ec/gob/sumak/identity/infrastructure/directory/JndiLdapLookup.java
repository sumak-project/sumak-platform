package ec.gob.sumak.identity.infrastructure.directory;

import java.util.HashSet;
import java.util.Hashtable;
import java.util.Optional;
import java.util.Set;
import javax.naming.Context;
import javax.naming.NamingEnumeration;
import javax.naming.NamingException;
import javax.naming.directory.Attribute;
import javax.naming.directory.DirContext;
import javax.naming.directory.InitialDirContext;
import javax.naming.directory.SearchControls;
import javax.naming.directory.SearchResult;
import javax.naming.ldap.Rdn;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** JNDI implementation: a read-only bind per lookup, bounded by connect and read timeouts. */
public final class JndiLdapLookup implements LdapLookup {
  private static final Logger LOG = LoggerFactory.getLogger(JndiLdapLookup.class);

  private final LdapDirectorySettings settings;

  public JndiLdapLookup(LdapDirectorySettings settings) {
    this.settings = settings;
  }

  @Override
  public Optional<Entry> findByUuid(String uuid) {
    long started = System.nanoTime();
    DirContext context = null;
    try {
      context = new InitialDirContext(environment());
      SearchResult user = searchUser(context, uuid);
      if (user == null) {
        return Optional.empty();
      }
      Attribute disabled = user.getAttributes().get(settings.disabledAttribute());
      boolean isDisabled = disabled != null && disabled.contains(settings.disabledValue());
      Set<String> groups = groupsOf(context, user.getNameInNamespace());
      return Optional.of(new Entry(uuid, isDisabled, groups));
    } catch (NamingException e) {
      throw new IllegalStateException("directory query failed", e);
    } finally {
      close(context);
      LOG.debug("ldap lookup finished duration_ms={}", (System.nanoTime() - started) / 1_000_000);
    }
  }

  private SearchResult searchUser(DirContext context, String uuid) throws NamingException {
    SearchControls controls = new SearchControls();
    controls.setSearchScope(SearchControls.SUBTREE_SCOPE);
    controls.setCountLimit(2);
    controls.setTimeLimit((int) settings.timeout().toMillis());
    controls.setReturningAttributes(new String[] {settings.disabledAttribute()});
    NamingEnumeration<SearchResult> found =
        context.search(
            settings.userBaseDn(),
            "(" + settings.uuidAttribute() + "={0})",
            new Object[] {uuid},
            controls);
    try {
      return found.hasMore() ? found.next() : null;
    } finally {
      found.close();
    }
  }

  private Set<String> groupsOf(DirContext context, String userDn) throws NamingException {
    SearchControls controls = new SearchControls();
    controls.setSearchScope(SearchControls.SUBTREE_SCOPE);
    controls.setTimeLimit((int) settings.timeout().toMillis());
    controls.setReturningAttributes(new String[] {"cn"});
    Set<String> groups = new HashSet<>();
    NamingEnumeration<SearchResult> found =
        context.search(settings.groupBaseDn(), "(member={0})", new Object[] {userDn}, controls);
    try {
      while (found.hasMore()) {
        Attribute cn = found.next().getAttributes().get("cn");
        if (cn != null) {
          groups.add(Rdn.unescapeValue(String.valueOf(cn.get())).toString());
        }
      }
    } finally {
      found.close();
    }
    return groups;
  }

  private Hashtable<String, Object> environment() {
    String timeout = String.valueOf(settings.timeout().toMillis());
    Hashtable<String, Object> env = new Hashtable<>();
    env.put(Context.INITIAL_CONTEXT_FACTORY, "com.sun.jndi.ldap.LdapCtxFactory");
    env.put(Context.PROVIDER_URL, settings.url().toString());
    env.put(Context.SECURITY_AUTHENTICATION, "simple");
    env.put(Context.SECURITY_PRINCIPAL, settings.bindDn());
    env.put(Context.SECURITY_CREDENTIALS, settings.bindPassword());
    env.put("com.sun.jndi.ldap.connect.timeout", timeout);
    env.put("com.sun.jndi.ldap.read.timeout", timeout);
    return env;
  }

  private static void close(DirContext context) {
    if (context != null) {
      try {
        context.close();
      } catch (NamingException e) {
        LOG.debug("ldap context close failed", e);
      }
    }
  }
}
