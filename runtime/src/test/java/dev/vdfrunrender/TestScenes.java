package dev.vdfrunrender;
import java.nio.file.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
/** Old audit scenes remain test fixtures after being removed from the playable asset list. */
public final class TestScenes {
 private TestScenes(){}
 public static String read(Path path)throws IOException{
  if(Files.exists(path))return Files.readString(path);
  if(path.toString().replace('\\','/').contains("/assets/vdfrunrender/vdf/audit/"))try(var in=TestScenes.class.getResourceAsStream("/retired-scenes/"+path.getFileName())){if(in!=null)return new String(in.readAllBytes(),StandardCharsets.UTF_8);}
  throw new NoSuchFileException(path.toString());
 }
}
