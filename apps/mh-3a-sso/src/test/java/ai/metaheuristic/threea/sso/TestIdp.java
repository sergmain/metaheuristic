/*
 * Metaheuristic, Copyright (C) 2017-2026, Innovation platforms, LLC
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, version 3 of the License.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package ai.metaheuristic.threea.sso;

import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.jspecify.annotations.Nullable;
import org.opensaml.core.xml.XMLObject;
import org.opensaml.core.xml.util.XMLObjectSupport;
import org.opensaml.saml.common.SAMLVersion;
import org.opensaml.core.xml.schema.XSString;
import org.opensaml.core.xml.schema.impl.XSStringBuilder;
import org.opensaml.saml.saml2.core.Assertion;
import org.opensaml.saml.saml2.core.Attribute;
import org.opensaml.saml.saml2.core.AttributeStatement;
import org.opensaml.saml.saml2.core.AttributeValue;
import org.opensaml.saml.saml2.core.Audience;
import org.opensaml.saml.saml2.core.AudienceRestriction;
import org.opensaml.saml.saml2.core.AuthnContext;
import org.opensaml.saml.saml2.core.AuthnContextClassRef;
import org.opensaml.saml.saml2.core.AuthnStatement;
import org.opensaml.saml.saml2.core.Conditions;
import org.opensaml.saml.saml2.core.Issuer;
import org.opensaml.saml.saml2.core.NameID;
import org.opensaml.saml.saml2.core.NameIDType;
import org.opensaml.saml.saml2.core.Response;
import org.opensaml.saml.saml2.core.Status;
import org.opensaml.saml.saml2.core.StatusCode;
import org.opensaml.saml.saml2.core.Subject;
import org.opensaml.saml.saml2.core.SubjectConfirmation;
import org.opensaml.saml.saml2.core.SubjectConfirmationData;
import org.opensaml.security.x509.BasicX509Credential;
import org.opensaml.xmlsec.SignatureSigningParameters;
import org.opensaml.xmlsec.signature.support.SignatureConstants;
import org.opensaml.xmlsec.signature.support.SignatureSupport;
import org.springframework.security.saml2.core.OpenSamlInitializationService;
import org.w3c.dom.Element;

import javax.xml.namespace.QName;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.StringWriter;
import java.math.BigInteger;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * A SAML 2.0 identity provider for tests: its own RSA key and self-signed certificate, made in-process - no key
 * material is committed - its metadata, and signed SAML responses as an identity provider posts them to MH's
 * assertion consumer.
 */
final class TestIdp {

    static {
        OpenSamlInitializationService.initialize();
    }

    static final String SSO_SERVICE_PATH = "/sso";

    final String entityId;
    private final KeyPair keyPair;
    private final X509Certificate certificate;

    TestIdp(String entityId) {
        this.entityId = entityId;
        try {
            final KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            this.keyPair = generator.generateKeyPair();
            final Instant now = Instant.now();
            final X500Name name = new X500Name("CN=mh-test-idp");
            this.certificate = new JcaX509CertificateConverter().getCertificate(
                    new JcaX509v3CertificateBuilder(name, BigInteger.valueOf(now.toEpochMilli()),
                            Date.from(now.minus(Duration.ofDays(1))), Date.from(now.plus(Duration.ofDays(3650))), name, keyPair.getPublic())
                            .build(new JcaContentSignerBuilder("SHA256withRSA").build(keyPair.getPrivate())));
        }
        catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    String ssoServiceLocation() {
        return entityId + SSO_SERVICE_PATH;
    }

    String metadataXml() {
        return metadataXml(false);
    }

    /** Phase 13: Keycloak's realm metadata says WantAuthnRequestsSigned="true", whatever its clients require. */
    String metadataXml(boolean wantAuthnRequestsSigned) {
        try {
            return """
                    <md:EntityDescriptor xmlns:md="urn:oasis:names:tc:SAML:2.0:metadata" entityID="%s">
                      <md:IDPSSODescriptor WantAuthnRequestsSigned="%s" protocolSupportEnumeration="urn:oasis:names:tc:SAML:2.0:protocol">
                        <md:KeyDescriptor use="signing">
                          <ds:KeyInfo xmlns:ds="http://www.w3.org/2000/09/xmldsig#">
                            <ds:X509Data><ds:X509Certificate>%s</ds:X509Certificate></ds:X509Data>
                          </ds:KeyInfo>
                        </md:KeyDescriptor>
                        <md:NameIDFormat>urn:oasis:names:tc:SAML:1.1:nameid-format:emailAddress</md:NameIDFormat>
                        <md:SingleSignOnService Binding="urn:oasis:names:tc:SAML:2.0:bindings:HTTP-Redirect" Location="%s"/>
                      </md:IDPSSODescriptor>
                    </md:EntityDescriptor>
                    """.formatted(entityId, wantAuthnRequestsSigned, Base64.getEncoder().encodeToString(certificate.getEncoded()), ssoServiceLocation());
        }
        catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** A response of this provider, its assertion signed with this provider's key; base64, as the HTTP-POST binding sends it. */
    String signedResponse(String assertionConsumer, String spEntityId, String nameId, @Nullable String inResponseTo) {
        return responseSignedBy(this, assertionConsumer, spEntityId, nameId, inResponseTo);
    }

    /** As {@link #signedResponse(String, String, String, String)}, the assertion carrying the attribute {@code groups}. */
    String signedResponse(String assertionConsumer, String spEntityId, String nameId, @Nullable String inResponseTo, List<String> groups) {
        return responseSignedBy(this, assertionConsumer, spEntityId, nameId, inResponseTo, groups);
    }

    /** A response that names this provider as its issuer but whose assertion is signed with the key of {@code signer}. */
    String responseSignedBy(TestIdp signer, String assertionConsumer, String spEntityId, String nameId, @Nullable String inResponseTo) {
        return responseSignedBy(signer, assertionConsumer, spEntityId, nameId, inResponseTo, List.of());
    }

    String responseSignedBy(TestIdp signer, String assertionConsumer, String spEntityId, String nameId, @Nullable String inResponseTo,
                            List<String> groups) {
        try {
            final Instant now = Instant.now();
            final Assertion assertion = build(Assertion.DEFAULT_ELEMENT_NAME);
            assertion.setID("_a" + UUID.randomUUID());
            assertion.setIssueInstant(now);
            assertion.setVersion(SAMLVersion.VERSION_20);
            assertion.setIssuer(issuer());

            final NameID name = build(NameID.DEFAULT_ELEMENT_NAME);
            name.setValue(nameId);
            name.setFormat(NameIDType.EMAIL);
            final SubjectConfirmationData confirmationData = build(SubjectConfirmationData.DEFAULT_ELEMENT_NAME);
            confirmationData.setRecipient(assertionConsumer);
            confirmationData.setNotOnOrAfter(now.plus(Duration.ofMinutes(5)));
            if (inResponseTo != null) {
                confirmationData.setInResponseTo(inResponseTo);
            }
            final SubjectConfirmation confirmation = build(SubjectConfirmation.DEFAULT_ELEMENT_NAME);
            confirmation.setMethod(SubjectConfirmation.METHOD_BEARER);
            confirmation.setSubjectConfirmationData(confirmationData);
            final Subject subject = build(Subject.DEFAULT_ELEMENT_NAME);
            subject.setNameID(name);
            subject.getSubjectConfirmations().add(confirmation);
            assertion.setSubject(subject);

            final Audience audience = build(Audience.DEFAULT_ELEMENT_NAME);
            audience.setURI(spEntityId);
            final AudienceRestriction audienceRestriction = build(AudienceRestriction.DEFAULT_ELEMENT_NAME);
            audienceRestriction.getAudiences().add(audience);
            final Conditions conditions = build(Conditions.DEFAULT_ELEMENT_NAME);
            conditions.setNotBefore(now.minus(Duration.ofMinutes(1)));
            conditions.setNotOnOrAfter(now.plus(Duration.ofMinutes(5)));
            conditions.getAudienceRestrictions().add(audienceRestriction);
            assertion.setConditions(conditions);

            final AuthnContextClassRef classRef = build(AuthnContextClassRef.DEFAULT_ELEMENT_NAME);
            classRef.setURI(AuthnContext.PPT_AUTHN_CTX);
            final AuthnContext authnContext = build(AuthnContext.DEFAULT_ELEMENT_NAME);
            authnContext.setAuthnContextClassRef(classRef);
            final AuthnStatement authnStatement = build(AuthnStatement.DEFAULT_ELEMENT_NAME);
            authnStatement.setAuthnInstant(now);
            authnStatement.setAuthnContext(authnContext);
            assertion.getAuthnStatements().add(authnStatement);

            if (!groups.isEmpty()) {
                final Attribute attribute = build(Attribute.DEFAULT_ELEMENT_NAME);
                attribute.setName("groups");
                for (String group : groups) {
                    final XSString value = new XSStringBuilder().buildObject(AttributeValue.DEFAULT_ELEMENT_NAME, XSString.TYPE_NAME);
                    value.setValue(group);
                    attribute.getAttributeValues().add(value);
                }
                final AttributeStatement attributes = build(AttributeStatement.DEFAULT_ELEMENT_NAME);
                attributes.getAttributes().add(attribute);
                assertion.getAttributeStatements().add(attributes);
            }

            final SignatureSigningParameters signing = new SignatureSigningParameters();
            signing.setSigningCredential(new BasicX509Credential(signer.certificate, signer.keyPair.getPrivate()));
            signing.setSignatureAlgorithm(SignatureConstants.ALGO_ID_SIGNATURE_RSA_SHA256);
            signing.setSignatureReferenceDigestMethod(SignatureConstants.ALGO_ID_DIGEST_SHA256);
            signing.setSignatureCanonicalizationAlgorithm(SignatureConstants.ALGO_ID_C14N_EXCL_OMIT_COMMENTS);
            SignatureSupport.signObject(assertion, signing);

            final StatusCode statusCode = build(StatusCode.DEFAULT_ELEMENT_NAME);
            statusCode.setValue(StatusCode.SUCCESS);
            final Status status = build(Status.DEFAULT_ELEMENT_NAME);
            status.setStatusCode(statusCode);

            final Response response = build(Response.DEFAULT_ELEMENT_NAME);
            response.setID("_r" + UUID.randomUUID());
            response.setIssueInstant(now);
            response.setVersion(SAMLVersion.VERSION_20);
            response.setDestination(assertionConsumer);
            if (inResponseTo != null) {
                response.setInResponseTo(inResponseTo);
            }
            response.setIssuer(issuer());
            response.setStatus(status);
            response.getAssertions().add(assertion);

            return Base64.getEncoder().encodeToString(serialize(XMLObjectSupport.marshall(response)).getBytes(UTF_8));
        }
        catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Issuer issuer() {
        final Issuer issuer = build(Issuer.DEFAULT_ELEMENT_NAME);
        issuer.setValue(entityId);
        return issuer;
    }

    @SuppressWarnings("unchecked")
    private static <T extends XMLObject> T build(QName name) {
        return (T) XMLObjectSupport.buildXMLObject(name);
    }

    private static String serialize(Element element) throws Exception {
        final Transformer transformer = TransformerFactory.newInstance().newTransformer();
        transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
        final StringWriter out = new StringWriter();
        transformer.transform(new DOMSource(element), new StreamResult(out));
        return out.toString();
    }
}
