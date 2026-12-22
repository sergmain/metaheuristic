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

package ai.metaheuristic.threea.emulator;

import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.jspecify.annotations.Nullable;
import org.opensaml.core.config.ConfigurationService;
import org.opensaml.core.xml.XMLObject;
import org.opensaml.core.xml.config.XMLObjectProviderRegistry;
import org.opensaml.core.xml.schema.XSString;
import org.opensaml.core.xml.schema.impl.XSStringBuilder;
import org.opensaml.core.xml.util.XMLObjectSupport;
import org.opensaml.saml.common.SAMLVersion;
import org.opensaml.saml.saml2.core.Assertion;
import org.opensaml.saml.saml2.core.Attribute;
import org.opensaml.saml.saml2.core.AttributeStatement;
import org.opensaml.saml.saml2.core.AttributeValue;
import org.opensaml.saml.saml2.core.Audience;
import org.opensaml.saml.saml2.core.AudienceRestriction;
import org.opensaml.saml.saml2.core.AuthnContext;
import org.opensaml.saml.saml2.core.AuthnContextClassRef;
import org.opensaml.saml.saml2.core.AuthnRequest;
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
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.StringWriter;
import java.math.BigInteger;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.cert.X509Certificate;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * plan 079, 2026-12-17 - the identity provider of the SSO emulator: a SAML 2.0 identity provider inside MH, for
 * evaluating a deployment (Fargate) that has no real one (user: "emulate traffic from SSO so MH will work in SSO
 * mode"). MH stores it in MH_SSO_PROVIDER like any provider ({@link SsoEmulatorRegistration}) and checks its responses
 * on MH's real SSO path - signature, group mapping, external account, bearer token.
 *
 * <p>Its RSA key and self-signed certificate are made when the Dispatcher starts and live in memory only; every start
 * registers its new certificate. Its metadata names a relative sign-in location, {@value #SSO_PATH}: the browser - or a
 * script - is sent there on the address it reached MH at, which on Fargate changes with every task.
 *
 * <p>Error code prefix: {@code 01.799.} (unique to this class).
 */
public final class EmulatedIdp {

    static {
        OpenSamlInitializationService.initialize();
    }

    public static final String ENTITY_ID = "urn:metaheuristic:mh-sso-emulator";
    public static final String SSO_PATH = "/mh-sso-emulator/sso";
    public static final String LOGIN_PATH = "/mh-sso-emulator/login";
    /** The attribute MH reads the groups from ({@code SsoSuccessHandler.GROUP_ATTRIBUTES}). */
    public static final String GROUPS_ATTRIBUTE = "groups";

    /** An AuthnRequest of MH is small; a larger one is not MH's. */
    static final int MAX_REQUEST_BYTES = 64 * 1024;
    private static final Duration VALIDITY = Duration.ofMinutes(5);

    /** What MH's AuthnRequest says: its ID, MH's entity ID (the issuer), where the response goes. */
    public record AuthnRequestInfo(String id, String spEntityId, String assertionConsumer) {}

    private final KeyPair keyPair;
    private final X509Certificate certificate;
    private final Clock clock;

    public EmulatedIdp(Clock clock) {
        this.clock = clock;
        try {
            final KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            this.keyPair = generator.generateKeyPair();
            final Instant now = clock.instant();
            final X500Name name = new X500Name("CN=mh-sso-emulator");
            this.certificate = new JcaX509CertificateConverter().getCertificate(
                    new JcaX509v3CertificateBuilder(name, BigInteger.valueOf(now.toEpochMilli()),
                            Date.from(now.minus(Duration.ofDays(1))), Date.from(now.plus(Duration.ofDays(3650))), name, keyPair.getPublic())
                            .build(new JcaContentSignerBuilder("SHA256withRSA").build(keyPair.getPrivate())));
        }
        catch (Exception e) {
            throw new IllegalStateException("01.799.010 the SSO emulator's key and certificate couldn't be made: " + e.getMessage(), e);
        }
    }

    /** The identity provider's SAML 2.0 metadata: entity ID, signing certificate, sign-in location (HTTP-Redirect). */
    public String metadataXml() {
        try {
            return """
                    <md:EntityDescriptor xmlns:md="urn:oasis:names:tc:SAML:2.0:metadata" entityID="%s">
                      <md:IDPSSODescriptor WantAuthnRequestsSigned="false" protocolSupportEnumeration="urn:oasis:names:tc:SAML:2.0:protocol">
                        <md:KeyDescriptor use="signing">
                          <ds:KeyInfo xmlns:ds="http://www.w3.org/2000/09/xmldsig#">
                            <ds:X509Data><ds:X509Certificate>%s</ds:X509Certificate></ds:X509Data>
                          </ds:KeyInfo>
                        </md:KeyDescriptor>
                        <md:NameIDFormat>urn:oasis:names:tc:SAML:1.1:nameid-format:emailAddress</md:NameIDFormat>
                        <md:SingleSignOnService Binding="urn:oasis:names:tc:SAML:2.0:bindings:HTTP-Redirect" Location="%s"/>
                      </md:IDPSSODescriptor>
                    </md:EntityDescriptor>
                    """.formatted(ENTITY_ID, Base64.getEncoder().encodeToString(certificate.getEncoded()), SSO_PATH);
        }
        catch (Exception e) {
            throw new IllegalStateException("01.799.020 the SSO emulator's metadata couldn't be made: " + e.getMessage(), e);
        }
    }

    /**
     * MH's AuthnRequest as the HTTP-Redirect binding carries it - base64 of the deflated XML.
     *
     * @throws IllegalArgumentException the value isn't an AuthnRequest naming an ID, an issuer and an assertion consumer
     */
    public static AuthnRequestInfo readRedirectRequest(@Nullable String samlRequest) {
        if (samlRequest == null || samlRequest.isBlank()) {
            throw new IllegalArgumentException("01.799.030 no SAMLRequest");
        }
        final byte[] xml;
        try {
            xml = inflate(Base64.getMimeDecoder().decode(samlRequest.strip()));
        }
        catch (IllegalArgumentException | DataFormatException e) {
            throw new IllegalArgumentException("01.799.040 the SAMLRequest isn't base64 of a deflated message");
        }
        final XMLObject message;
        try (InputStream in = new ByteArrayInputStream(xml)) {
            final XMLObjectProviderRegistry registry = Objects.requireNonNull(ConfigurationService.get(XMLObjectProviderRegistry.class));
            message = XMLObjectSupport.unmarshallFromInputStream(Objects.requireNonNull(registry.getParserPool()), in);
        }
        catch (Exception e) {
            throw new IllegalArgumentException("01.799.050 the SAMLRequest isn't a SAML message: " + e.getMessage());
        }
        if (!(message instanceof AuthnRequest request)) {
            throw new IllegalArgumentException("01.799.060 the SAMLRequest isn't an AuthnRequest");
        }
        final String id = request.getID();
        final String issuer = request.getIssuer() == null ? null : request.getIssuer().getValue();
        final String acs = request.getAssertionConsumerServiceURL();
        if (id == null || id.isBlank() || issuer == null || issuer.isBlank() || acs == null || acs.isBlank()) {
            throw new IllegalArgumentException("01.799.070 the AuthnRequest names no ID, issuer or assertion consumer");
        }
        return new AuthnRequestInfo(id, issuer, acs);
    }

    /** A response to the request, its assertion signed with this start's key; base64, as the HTTP-POST binding sends it. */
    public String signedResponse(AuthnRequestInfo request, String nameId, List<String> groups) {
        try {
            final Instant now = clock.instant();
            final Assertion assertion = build(Assertion.DEFAULT_ELEMENT_NAME);
            assertion.setID("_a" + UUID.randomUUID());
            assertion.setIssueInstant(now);
            assertion.setVersion(SAMLVersion.VERSION_20);
            assertion.setIssuer(issuer());

            final NameID name = build(NameID.DEFAULT_ELEMENT_NAME);
            name.setValue(nameId);
            name.setFormat(NameIDType.EMAIL);
            final SubjectConfirmationData confirmationData = build(SubjectConfirmationData.DEFAULT_ELEMENT_NAME);
            confirmationData.setRecipient(request.assertionConsumer());
            confirmationData.setNotOnOrAfter(now.plus(VALIDITY));
            confirmationData.setInResponseTo(request.id());
            final SubjectConfirmation confirmation = build(SubjectConfirmation.DEFAULT_ELEMENT_NAME);
            confirmation.setMethod(SubjectConfirmation.METHOD_BEARER);
            confirmation.setSubjectConfirmationData(confirmationData);
            final Subject subject = build(Subject.DEFAULT_ELEMENT_NAME);
            subject.setNameID(name);
            subject.getSubjectConfirmations().add(confirmation);
            assertion.setSubject(subject);

            final Audience audience = build(Audience.DEFAULT_ELEMENT_NAME);
            audience.setURI(request.spEntityId());
            final AudienceRestriction audienceRestriction = build(AudienceRestriction.DEFAULT_ELEMENT_NAME);
            audienceRestriction.getAudiences().add(audience);
            final Conditions conditions = build(Conditions.DEFAULT_ELEMENT_NAME);
            conditions.setNotBefore(now.minus(Duration.ofMinutes(1)));
            conditions.setNotOnOrAfter(now.plus(VALIDITY));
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
                attribute.setName(GROUPS_ATTRIBUTE);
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
            signing.setSigningCredential(new BasicX509Credential(certificate, keyPair.getPrivate()));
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
            response.setDestination(request.assertionConsumer());
            response.setInResponseTo(request.id());
            response.setIssuer(issuer());
            response.setStatus(status);
            response.getAssertions().add(assertion);

            return Base64.getEncoder().encodeToString(serialize(XMLObjectSupport.marshall(response)).getBytes(UTF_8));
        }
        catch (Exception e) {
            throw new IllegalStateException("01.799.080 the SSO emulator couldn't sign a response: " + e.getMessage(), e);
        }
    }

    private static byte[] inflate(byte[] deflated) throws DataFormatException {
        final Inflater inflater = new Inflater(true);
        try {
            inflater.setInput(deflated);
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            final byte[] buffer = new byte[4096];
            while (!inflater.finished()) {
                final int n = inflater.inflate(buffer);
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) {
                    throw new DataFormatException("truncated");
                }
                out.write(buffer, 0, n);
                if (out.size() > MAX_REQUEST_BYTES) {
                    throw new DataFormatException("larger than " + MAX_REQUEST_BYTES + " bytes");
                }
            }
            return out.toByteArray();
        }
        finally {
            inflater.end();
        }
    }

    private static Issuer issuer() {
        final Issuer issuer = build(Issuer.DEFAULT_ELEMENT_NAME);
        issuer.setValue(ENTITY_ID);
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
