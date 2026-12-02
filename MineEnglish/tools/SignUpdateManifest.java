import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.Signature;
import java.util.Arrays;
import java.util.Base64;

class SignUpdateManifest {
    public static void main(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException("Usage: key.p12 payload.json update.json");
        String configured = System.getenv("MINE_ENGLISH_SIGNER_PASSWORD");
        char[] password = (configured == null ? "android" : configured).toCharArray();
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        PrivateKey key;
        try (InputStream input = Files.newInputStream(Path.of(args[0]))) {
            keyStore.load(input, password);
            key = (PrivateKey) keyStore.getKey("mineenglish", password);
        } finally {
            Arrays.fill(password, '\0');
        }
        byte[] payload = Files.readAllBytes(Path.of(args[1]));
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(key);
        signer.update(payload);
        Base64.Encoder encoder = Base64.getEncoder();
        String envelope = "{\"payload\":\"" + encoder.encodeToString(payload)
            + "\",\"signature\":\"" + encoder.encodeToString(signer.sign()) + "\"}\n";
        Files.writeString(Path.of(args[2]), envelope, StandardCharsets.UTF_8);
    }
}
