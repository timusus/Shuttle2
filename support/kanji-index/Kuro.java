// Usage: Kuro <words.txt> <out.tsv>. Writes each word TAB its katakana reading (the surface for unknown tokens).
import com.atilika.kuromoji.ipadic.Token;
import com.atilika.kuromoji.ipadic.Tokenizer;
import java.nio.file.Files;
import java.nio.file.Path;

public class Kuro {
    public static void main(String[] args) throws Exception {
        Tokenizer tokenizer = new Tokenizer();
        StringBuilder out = new StringBuilder();
        for (String word : Files.readAllLines(Path.of(args[0]))) {
            out.append(word).append('\t');
            for (Token token : tokenizer.tokenize(word)) {
                String reading = token.getReading();
                out.append(reading == null || "*".equals(reading) ? token.getSurface() : reading);
            }
            out.append('\n');
        }
        Files.writeString(Path.of(args[1]), out.toString());
    }
}
