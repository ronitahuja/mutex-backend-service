import java.io.*;
import org.apache.commons.compress.archivers.tar.*;
import java.util.zip.*;

public class TestZipExtractor {
    public static void main(String[] args) {
        String s3Key = "storage/projects/6a23ee5975d3a10e8849f4e6.zip";
        File tempTar = null;
        try {
            tempTar = File.createTempFile("test-sync-", ".tar");
            System.out.println("Temp tar created: " + tempTar.getAbsolutePath());
            try (InputStream s3Stream = new FileInputStream(s3Key);
                 FileOutputStream fos = new FileOutputStream(tempTar);
                 TarArchiveOutputStream tarOut = new TarArchiveOutputStream(fos);
                 ZipInputStream zipIn = new ZipInputStream(s3Stream)) {
                
                tarOut.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
                ZipEntry zipEntry;
                int count = 0;
                while ((zipEntry = zipIn.getNextEntry()) != null) {
                    if (zipEntry.isDirectory()) continue;
                    
                    byte[] content = zipIn.readAllBytes();
                    TarArchiveEntry tarEntry = new TarArchiveEntry(zipEntry.getName());
                    tarEntry.setSize(content.length);
                    tarOut.putArchiveEntry(tarEntry);
                    tarOut.write(content);
                    tarOut.closeArchiveEntry();
                    count++;
                }
                System.out.println("Extracted " + count + " entries.");
            }
            System.out.println("Tar size: " + tempTar.length());
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            if (tempTar != null) tempTar.delete();
        }
    }
}
