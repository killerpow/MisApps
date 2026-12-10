import java.io.*;import java.util.*;
public class PruebaMp3{public static void main(String[] a)throws Exception{
 int n=44100*30; byte[] pcm=new byte[n*4]; Random r=new Random(1);
 for(int i=0;i<n;i++){double t=i/44100.0;int l=(int)(12000*Math.sin(2*Math.PI*440*t)+r.nextGaussian()*500),rr=(int)(8000*Math.sin(2*Math.PI*660*t));
  pcm[i*4]=(byte)l;pcm[i*4+1]=(byte)(l>>8);pcm[i*4+2]=(byte)rr;pcm[i*4+3]=(byte)(rr>>8);}
 new FileOutputStream("orig.raw").write(pcm);
 for(int q: new int[]{2,5}){
  long t0=System.currentTimeMillis();
  com.juanmi.apps.Mp3 m=new com.juanmi.apps.Mp3("q"+q+".mp3",320,q,Arrays.asList("TIT2=Canción de prueba","TPE1=Juanmi","TALB=Álbum","TRCK=3/12","TYER=2026"),new byte[]{(byte)0xFF,(byte)0xD8,(byte)0xFF,(byte)0xD9},"image/jpeg");
  for(int o=0;o<pcm.length;o+=2352*27)m.escribir(pcm,o,Math.min(2352*27,pcm.length-o));
  m.cerrar(); System.out.println("calidad "+q+": "+(System.currentTimeMillis()-t0)+" ms para 30 s de audio, "+new File("q"+q+".mp3").length()+" bytes");
 }
 com.juanmi.apps.Flac f=new com.juanmi.apps.Flac("p.flac",44100,Arrays.asList("TITLE=Canción","ARTIST=Juanmi"),null,null);
 long t0=System.currentTimeMillis();for(int o=0;o<pcm.length;o+=2352*27)f.escribir(pcm,o,Math.min(2352*27,pcm.length-o));f.cerrar();
 System.out.println("flac: "+(System.currentTimeMillis()-t0)+" ms, "+new File("p.flac").length()+" bytes");
}}
