package com.example.lagwatch;

import java.lang.reflect.Method;
import org.bukkit.Bukkit;
import org.bukkit.plugin.RegisteredServiceProvider;

final class SparkHook {
   private final Object tpsStat;
   private final Method tpsPoll;
   private final Object tpsWindow;
   private final Object msptStat;
   private final Method msptPoll;
   private final Object msptWindow;
   private final Method msptMean;
   private final Method msptMax;

   private SparkHook(Object tpsStat, Method tpsPoll, Object tpsWindow, Object msptStat, Method msptPoll, Object msptWindow, Method msptMean, Method msptMax) {
      this.tpsStat = tpsStat;
      this.tpsPoll = tpsPoll;
      this.tpsWindow = tpsWindow;
      this.msptStat = msptStat;
      this.msptPoll = msptPoll;
      this.msptWindow = msptWindow;
      this.msptMean = msptMean;
      this.msptMax = msptMax;
   }

   static SparkHook tryCreate() {
      try {
         Class<?> sparkClass = findSparkClass();
         if (sparkClass == null) {
            return null;
         }

         RegisteredServiceProvider<?> reg = Bukkit.getServicesManager().getRegistration(sparkClass);
         if (reg == null) {
            return null;
         }

         Object spark = reg.getProvider();
         ClassLoader cl = sparkClass.getClassLoader();
         Object tps = sparkClass.getMethod("tps").invoke(spark);
         Object mspt = sparkClass.getMethod("mspt").invoke(spark);
         if (tps == null) {
            return null;
         }

         Class<?> tpsIface = Class.forName("me.lucko.spark.api.statistic.types.DoubleStatistic", true, cl);
         Method tpsPoll = findPoll(tpsIface);
         Object tpsWindow = enumConstant(cl, "me.lucko.spark.api.statistic.StatisticWindow$TicksPerSecond", "SECONDS_10");
         Method msptPoll = null;
         Method mean = null;
         Method max = null;
         Object msptWindow = null;
         if (mspt != null) {
            Class<?> genIface = Class.forName("me.lucko.spark.api.statistic.types.GenericStatistic", true, cl);
            msptPoll = findPoll(genIface);
            msptWindow = enumConstant(cl, "me.lucko.spark.api.statistic.StatisticWindow$MillisPerTick", "SECONDS_10");
            Class<?> avg = Class.forName("me.lucko.spark.api.statistic.misc.DoubleAverageInfo", true, cl);
            mean = avg.getMethod("mean");
            max = avg.getMethod("max");
         }

         SparkHook hook = new SparkHook(tps, tpsPoll, tpsWindow, mspt, msptPoll, msptWindow, mean, max);
         hook.tps();
         return hook;
      } catch (Throwable t) {
         return null;
      }
   }

   double tps() throws ReflectiveOperationException {
      return ((Number)this.tpsPoll.invoke(this.tpsStat, this.tpsWindow)).doubleValue();
   }

   double[] mspt() {
      if (this.msptStat == null) {
         return null;
      }

      try {
         Object info = this.msptPoll.invoke(this.msptStat, this.msptWindow);
         return new double[]{((Number)this.msptMean.invoke(info)).doubleValue(), ((Number)this.msptMax.invoke(info)).doubleValue()};
      } catch (Throwable t) {
         return null;
      }
   }

   private static Class<?> findSparkClass() {
      for (Class<?> c : Bukkit.getServicesManager().getKnownServices()) {
         if (c.getName().equals("me.lucko.spark.api.Spark")) {
            return c;
         }
      }

      return null;
   }

   private static Method findPoll(Class<?> iface) throws NoSuchMethodException {
      for (Method m : iface.getMethods()) {
         if (m.getName().equals("poll") && m.getParameterCount() == 1) {
            return m;
         }
      }

      throw new NoSuchMethodException(iface.getName() + ".poll");
   }

   private static Object enumConstant(ClassLoader cl, String className, String name) throws ClassNotFoundException {
      Class enumClass = Class.forName(className, true, cl);
      return Enum.valueOf(enumClass, name);
   }
}
