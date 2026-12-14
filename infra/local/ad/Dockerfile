# Local Microsoft-compatible Active Directory domain controller (Samba AD DC 4.17, SCRUM-246).
# Local stand-in only: synthetic data, throwaway credentials, no AWS Directory Service / real AD involved.
# Base pinned by digest (debian 12.15); Samba pinned to the 4.17.12 Debian series.
FROM debian@sha256:e67eeead736ff7bbe258ef088bff683635c561b1fcfefad0806c1df4ab49ce0e
ENV DEBIAN_FRONTEND=noninteractive LANG=C.UTF-8
RUN apt-get update \
 && apt-get install -y --no-install-recommends \
      samba=2:4.17.12* samba-ad-dc=2:4.17.12* samba-dsdb-modules=2:4.17.12* samba-ad-provision=2:4.17.12* \
      winbind krb5-user ldb-tools ldap-utils openssl ca-certificates tini \
 && rm -rf /var/lib/apt/lists/* /etc/samba/smb.conf
COPY entrypoint.sh seed-staff.sh /opt/sumak-ad/
RUN chmod 0755 /opt/sumak-ad/*.sh
ENTRYPOINT ["/usr/bin/tini", "--", "/opt/sumak-ad/entrypoint.sh"]
