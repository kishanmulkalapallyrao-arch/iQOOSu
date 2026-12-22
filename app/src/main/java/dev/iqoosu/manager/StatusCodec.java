package dev.iqoosu.manager;

final class StatusCodec {
    static Integer rootCommandExitCode(String output) {
        if(output==null)return null;
        String[] lines=output.split("\n");
        for(int i=lines.length-1;i>=0;i--){
            String line=lines[i].trim();if(line.isEmpty())continue;
            if(!line.matches("IQOOSU_RESULT=(0|[1-9][0-9]{0,2})"))return null;
            int code=Integer.parseInt(line.substring(14));return code<=255?code:null;
        }
        return null;
    }
    static boolean rootCommandSucceeded(String output) {
        // Only the final nonempty line is the wrapper's exit status. Earlier
        // output or lookalikes such as RESULT=01 cannot establish success.
        if (output == null) return false;
        String[] lines=output.split("\n");
        for(int i=lines.length-1;i>=0;i--) {
            String line=lines[i].trim();
            if(!line.isEmpty())return line.equals("IQOOSU_RESULT=0");
        }
        return false;
    }
    static byte[] hexSignature(String hex) {
        if (hex == null || hex.isEmpty() || (hex.length() & 1) != 0)
            throw new IllegalArgumentException("Missing or malformed hexadecimal signature");
        byte[] bytes = new byte[hex.length()/2];
        for (int i=0;i<bytes.length;i++) {
            int hi=Character.digit(hex.charAt(i*2),16), lo=Character.digit(hex.charAt(i*2+1),16);
            if(hi<0 || lo<0)throw new IllegalArgumentException("Invalid hexadecimal signature");
            bytes[i]=(byte)((hi<<4)|lo);
        }
        return bytes;
    }
    static String seccompValue(String procStatus) {
        for(String line:procStatus.split("\n")) {
            int colon=line.indexOf(':');
            if(colon>0 && line.substring(0,colon).trim().equals("Seccomp")) {
                String value=line.substring(colon+1).trim();
                return value.matches("[012]")?value:"Unknown";
            }
        }
        return "Unknown";
    }
    static String seccompLabel(String value) {
        switch(value==null?"":value.trim()) {
            case "0":return "Disabled (0)";
            case "1":return "Strict (1)";
            case "2":return "Filter enabled (2)";
            default:return "Unavailable";
        }
    }
}
