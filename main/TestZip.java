import java.io.*;
import java.nio.file.*;
import org.apache.commons.compress.archivers.tar.*;
import org.apache.commons.compress.archivers.zip.*;
import java.util.zip.ZipInputStream;

public class TestZip {
    public static void main(String[] args) throws Exception {
        File zipFile = new File("storage/projects/6a23ee5975d3a10e8849f4e6.zip");
        System.out.println("File length: " + zipFile.length());
        
        try (InputStream s3Stream = new FileInputStream(zipFile)) {
            ByteArrayOutputStream tarBaos = new ByteArrayOutputStream();
            try (TarArchiveOutputStream tarOut = new TarArchiveOutputStream(tarBaos);
                 ZipArchiveInputStream zipIn = new ZipArchiveInputStream(s3Stream)) {
                
                ZipArchiveEntry zipEntry;
                int count = 0;
                while ((zipEntry = zipIn.getNextEntry()) != null) {
                    if (zipEntry.isDirectory()) continue;
                    count++;
                }
                System.out.println("Entries found: " + count);
            }
        }
    }
}
